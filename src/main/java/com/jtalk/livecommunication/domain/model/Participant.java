package com.sadafm.livecommunication.domain.model;

import com.sadafm.livecommunication.domain.enums.ParticipantRole;
import com.sadafm.livecommunication.domain.enums.PresenceStatus;

import java.util.UUID;

public record Participant(UUID userId, ParticipantRole role, PresenceStatus status, boolean isModerator) {

    public Participant(UUID userId, ParticipantRole role, PresenceStatus status) {
        this(userId, role, status, false);
    }
}
