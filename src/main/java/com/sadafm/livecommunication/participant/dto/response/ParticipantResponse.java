package com.sadafm.livecommunication.participant.dto.response;

import com.sadafm.livecommunication.participant.domain.ParticipantRole;
import com.sadafm.livecommunication.presence.domain.PresenceStatus;
import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

@Serdeable.Serializable
public record ParticipantResponse(UUID userId, ParticipantRole role, PresenceStatus status, boolean isModerator) {

    public ParticipantResponse(UUID userId, ParticipantRole role, PresenceStatus status) {
        this(userId, role, status, false);
    }
}
