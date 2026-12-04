package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import com.sadafm.livecommunication.stage.repository.StageRepository.MicrophoneState;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class HotSeatMicrophonePolicyImpl implements HotSeatMicrophonePolicy {
    private final EngagementRepository engagement;
    private final StageRepository stage;
    private final LiveKitGateway gateway;

    @Override
    public boolean canPublish(UUID roomId, UUID userId, UUID hostId, boolean onStage, boolean hostMuted) {
        if (!onStage) return false;
        if (hostId.equals(userId)) return true;
        return !hostMuted && isTurnAllowed(roomId, userId, hostId);
    }

    @Override
    public boolean isTurnAllowed(UUID roomId, UUID userId, UUID hostId) {
        if (hostId.equals(userId)) return true;
        Engagement.Activity activity = engagement.snapshot(roomId, userId).activity();
        return activity == null || activity.type() != Engagement.Mode.HOT_SEAT
                || userId.equals(turnSpeakerId(activity, hostId));
    }

    @Override
    public void synchronize(UUID roomId, UUID hostId, Engagement.Activity activity) {
        MicrophoneState state = stage.microphoneState(roomId);
        List<UUID> blocked = state.speakers().stream()
                .filter(userId -> !canPublish(roomId, hostId, userId, state, activity))
                .toList();
        List<UUID> allowed = state.speakers().stream()
                .filter(userId -> canPublish(roomId, hostId, userId, state, activity))
                .toList();

        RuntimeException failure = null;
        for (UUID userId : blocked) {
            try {
                gateway.setPublishPermission(roomId, userId, false);
            } catch (RuntimeException error) {
                failure = accumulate(failure, error);
            }
            try {
                gateway.muteMicrophone(roomId, userId);
            } catch (RuntimeException error) {
                failure = accumulate(failure, error);
            }
        }
        if (failure != null) throw failure;

        for (UUID userId : allowed) {
            gateway.setPublishPermission(roomId, userId, true);
        }
    }

    private boolean canPublish(UUID roomId, UUID hostId, UUID userId, MicrophoneState state,
                               Engagement.Activity activity) {
        if (hostId.equals(userId)) return true;
        if (state.hostMuted().contains(userId)) return false;
        return activity == null || activity.type() != Engagement.Mode.HOT_SEAT
                || userId.equals(turnSpeakerId(activity, hostId));
    }

    private UUID turnSpeakerId(Engagement.Activity activity, UUID hostId) {
        if (activity.speakerUserId() != null) return activity.speakerUserId();
        if (activity.authorId() != null) return activity.authorId();
        return hostId;
    }

    private RuntimeException accumulate(RuntimeException current, RuntimeException next) {
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }
}
