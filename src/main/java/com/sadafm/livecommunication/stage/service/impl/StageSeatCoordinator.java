package com.sadafm.livecommunication.stage.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import com.sadafm.livecommunication.stage.service.StageSeatSynchronizer;
import com.sadafm.livecommunication.stage.service.StageSeatSynchronizer.SeatConfiguration;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@Singleton
@Slf4j
@RequiredArgsConstructor
class StageSeatCoordinator implements StageSeatSynchronizer {

    private final StageRepository stage;
    private final EngagementRepository engagement;
    private final LeaseRepository leases;
    private final PresenceRepository presence;
    private final LiveKitGateway gateway;
    private final RoomEvents events;
    private final HotSeatMicrophonePolicy microphonePolicy;
    private final Clock clock;

    boolean tryClaimOrReconcile(VoiceRoom room, UUID userId) {
        return stage.tryClaimStageSeat(room.id(), userId, room.maxStageSeats())
                || (reconcileGhostSpeakers(room) && stage.tryClaimStageSeat(room.id(), userId, room.maxStageSeats()));
    }

    void configure(VoiceRoom room, UUID userId) {
        UUID roomId = room.id();
        configureSeat(roomId, userId, () -> new SeatConfiguration(authority(room, userId),
                stage.seatJoinedAtMillis(roomId, userId).orElseGet(clock::millis), 0));
    }

    @Override
    public void configureSeat(UUID roomId, UUID userId, Supplier<SeatConfiguration> configuration) {
        try {
            stage.clearUserMuteStates(roomId, userId);
            stage.setSelfMuted(roomId, userId, true);
            SeatConfiguration seat = configuration.get();
            UUID hostId = UUID.fromString(engagement.hostId(roomId));
            boolean canPublish = microphonePolicy.canPublish(roomId, userId, hostId, true, false);
            updateParticipant(
                    roomId, userId, seat.authority(), seat.joinedAt(), seat.softExpiresAt(), canPublish);
        } catch (RuntimeException failure) {
            rollback(roomId, userId, failure);
            throw failure;
        }
    }

    boolean reconcileGhostSpeakers(VoiceRoom room) {
        UUID roomId = room.id();
        List<UUID> speakers = stage.speakerIds(roomId);
        if (speakers.isEmpty()) {
            return false;
        }
        Set<UUID> liveIds;
        try {
            liveIds = gateway.listParticipantIds(roomId);
        } catch (RuntimeException e) {
            log.warn("Could not list LiveKit participants for ghost-seat reconciliation in room {}", roomId, e);
            return false;
        }
        Set<UUID> activeLeases = leases.activeSpeakerLeases(roomId, speakers);
        boolean evicted = false;
        for (UUID speakerId : speakers) {
            if (room.isHost(speakerId) || liveIds.contains(speakerId) || activeLeases.contains(speakerId)) {
                continue;
            }
            if (stage.releaseSeatOnly(roomId, speakerId)) {
                stage.clearUserMuteStates(roomId, speakerId);
                presence.remove(roomId, speakerId);
                evicted = true;
                log.info("Lazy self-heal evicted ghost speaker {} from room {}", speakerId, roomId);
            }
        }
        if (evicted) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, null);
        }
        return evicted;
    }

    void syncParticipant(VoiceRoom room, UUID userId) {
        UUID roomId = room.id();
        long joinedAt = stage.seatJoinedAtMillis(roomId, userId).orElseGet(clock::millis);
        boolean hostMuted = stage.muteState(roomId, userId).hostMuted();
        boolean canPublish = microphonePolicy.canPublish(
                roomId, userId, room.hostId(), true, hostMuted);
        updateParticipant(roomId, userId, authority(room, userId), joinedAt, 0, canPublish);
    }

    private RoomAuthority authority(VoiceRoom room, UUID userId) {
        return room.isHost(userId) ? RoomAuthority.HOST
                : stage.isModerator(room.id(), userId) ? RoomAuthority.MODERATOR : RoomAuthority.MEMBER;
    }

    private void updateParticipant(
            UUID roomId,
            UUID userId,
            RoomAuthority authority,
            long joinedAt,
            long softExpiresAt,
            boolean canPublish) {
        gateway.updateParticipantState(roomId, userId, canPublish, Map.of(
                "authority", authority.name(),
                "position", "ON_STAGE",
                "seatJoinedAt", Long.toString(joinedAt),
                "seatMode", softExpiresAt > 0 ? "MICRO_MIC" : "",
                "softExpiresAt", softExpiresAt > 0 ? Long.toString(softExpiresAt) : ""));
    }

    private void rollback(UUID roomId, UUID userId, RuntimeException failure) {
        try {
            stage.releaseSeatOnly(roomId, userId);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
        try {
            stage.clearUserMuteStates(roomId, userId);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
        try {
            gateway.updateParticipantState(roomId, userId, false, Map.of(
                    "position", "AUDIENCE",
                    "seatJoinedAt", "",
                    "seatMode", "",
                    "softExpiresAt", ""));
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }
}
