package com.sadafm.livecommunication.domain.model;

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
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> hostMuted,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> pendingInvites,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<StageInviteInfo> pendingInviteDetails) {

    public StageState {
        speakers = List.copyOf(speakers);
        handRaiseQueue = List.copyOf(handRaiseQueue);
        moderators = moderators == null || moderators.isEmpty() ? null : List.copyOf(moderators);
        hostMuted = hostMuted == null || hostMuted.isEmpty() ? null : List.copyOf(hostMuted);
        pendingInvites = pendingInvites == null || pendingInvites.isEmpty() ? null : List.copyOf(pendingInvites);
        pendingInviteDetails = pendingInviteDetails == null || pendingInviteDetails.isEmpty()
                ? null
                : List.copyOf(pendingInviteDetails);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue) {
        this(speakers, handRaiseQueue, null, null, null, null);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue,
                      @Nullable List<UUID> moderators, @Nullable List<UUID> hostMuted) {
        this(speakers, handRaiseQueue, moderators, hostMuted, null, null);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue,
                      @Nullable List<UUID> moderators, @Nullable List<UUID> hostMuted,
                      @Nullable List<UUID> pendingInvites) {
        this(speakers, handRaiseQueue, moderators, hostMuted, pendingInvites, null);
    }
}