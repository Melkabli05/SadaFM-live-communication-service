package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.participant.domain.ParticipantRole;
import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.room.repository.SpeakerProfileRepository;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.room.service.RoomParticipantAttributes;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class RoomSessionFactory {

    private final LiveKitGateway gateway;
    private final LiveStatsRepository liveStats;
    private final SpeakerProfileRepository speakerProfiles;
    private final StageRepository stage;
    private final HotSeatMicrophonePolicy microphonePolicy;
    private final RoomParticipantAttributes participantAttributes;
    private final RoomMapper mapper;

    RoomSessionResponse create(VoiceRoom room, UUID userId, boolean onStage) {
        return create(room, userId, onStage, stage.isModerator(room.id(), userId));
    }

    RoomSessionResponse create(VoiceRoom room, UUID userId, boolean onStage, boolean isModerator) {
        var live = liveStats.findForSession(room.id(), userId);
        StageRepository.MuteState mute = onStage
                ? stage.muteState(room.id(), userId)
                : new StageRepository.MuteState(false, false);
        boolean canPublish = microphonePolicy.canPublish(
                room.id(), userId, room.hostId(), onStage, mute.hostMuted());
        RoomAuthority authority = room.isHost(userId) ? RoomAuthority.HOST
                : isModerator ? RoomAuthority.MODERATOR : RoomAuthority.MEMBER;
        String position = onStage
                ? "ON_STAGE"
                : stage.isQueued(room.id(), userId) ? "QUEUED" : "AUDIENCE";
        Long seatJoinedAt = onStage ? stage.seatJoinedAtMillis(room.id(), userId).orElse(null) : null;
        ParticipantPreview profile = profilePreview(userId);
        var attributes = participantAttributes.create(room.id(), userId, authority, position, profile, seatJoinedAt, onStage);
        return new RoomSessionResponse(
                mapper.toResponse(room, live.stats()),
                gateway.serverUrl(),
                gateway.generateToken(room.id(), userId, canPublish, profile, attributes),
                room.roleOf(userId, onStage),
                canPublish,
                live.chatMuted(),
                mute.selfMuted(),
                mute.hostMuted(),
                null,
                isModerator);
    }

    ParticipantPreview profilePreview(UUID userId) {
        RoomSpeakerSummary summary = speakerProfiles.findSummaries(List.of(userId)).get(userId);
        return summary == null
                ? null
                : new ParticipantPreview(summary.id(), summary.displayName(), summary.avatarUrl(), summary.nativeLanguage(), false);
    }
}
