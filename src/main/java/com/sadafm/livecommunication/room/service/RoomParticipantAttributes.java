package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.media.util.LiveKitParticipantAttributes;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
public class RoomParticipantAttributes {

    private final EngagementRepository engagement;

    public Map<String, String> create(
            UUID roomId,
            UUID userId,
            RoomAuthority authority,
            String position,
            @Nullable ParticipantPreview profile,
            @Nullable Long seatJoinedAt,
            boolean onStage) {
        Map<String, String> attributes = LiveKitParticipantAttributes.create(
                authority,
                position,
                profile == null ? null : profile.displayName(),
                profile == null ? null : profile.avatarUrl(),
                seatJoinedAt);
        var seatPass = onStage ? engagement.seatPass(roomId, userId) : null;
        if (seatPass == null) {
            return attributes;
        }
        var withSeatMode = new LinkedHashMap<>(attributes);
        withSeatMode.put("seatMode", "MICRO_MIC");
        withSeatMode.put("softExpiresAt", Long.toString(seatPass.softExpiresAt()));
        return Map.copyOf(withSeatMode);
    }
}
