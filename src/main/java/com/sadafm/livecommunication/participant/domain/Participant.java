package com.sadafm.livecommunication.participant.domain;


import com.sadafm.livecommunication.presence.domain.PresenceStatus;
import java.util.UUID;

public record Participant(UUID userId, ParticipantRole role, PresenceStatus status, boolean isModerator) {

    public Participant(UUID userId, ParticipantRole role, PresenceStatus status) {
        this(userId, role, status, false);
    }
}
