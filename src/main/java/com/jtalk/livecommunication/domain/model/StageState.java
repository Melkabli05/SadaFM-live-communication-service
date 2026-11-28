package com.jtalk.livecommunication.domain.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Serdeable
public record StageState(
        List<UUID> speakers,
        List<UUID> handRaiseQueue,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> moderators,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> hostMuted) {

    public StageState {
        speakers = List.copyOf(speakers);
        handRaiseQueue = List.copyOf(handRaiseQueue);
        moderators = moderators == null || moderators.isEmpty() ? null : List.copyOf(moderators);
        hostMuted = hostMuted == null || hostMuted.isEmpty() ? null : List.copyOf(hostMuted);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue) {
        this(speakers, handRaiseQueue, null, null);
    }
}