package com.sadafm.livecommunication.stage.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sadafm.livecommunication.stage.dto.response.QueueEntryResponse;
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
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<StageInviteInfo> pendingInviteDetails,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<QueueEntryResponse> queue) {

    public StageState {
        speakers = List.copyOf(speakers);
        handRaiseQueue = List.copyOf(handRaiseQueue);
        moderators = moderators == null || moderators.isEmpty() ? null : List.copyOf(moderators);
        hostMuted = hostMuted == null || hostMuted.isEmpty() ? null : List.copyOf(hostMuted);
        pendingInvites = pendingInvites == null || pendingInvites.isEmpty() ? null : List.copyOf(pendingInvites);
        pendingInviteDetails = pendingInviteDetails == null || pendingInviteDetails.isEmpty()
                ? null
                : List.copyOf(pendingInviteDetails);
        queue = queue == null || queue.isEmpty() ? null : List.copyOf(queue);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue) {
        this(speakers, handRaiseQueue, null, null, null, null, null);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue,
                      @Nullable List<UUID> moderators, @Nullable List<UUID> hostMuted) {
        this(speakers, handRaiseQueue, moderators, hostMuted, null, null, null);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue,
                      @Nullable List<UUID> moderators, @Nullable List<UUID> hostMuted,
                      @Nullable List<UUID> pendingInvites) {
        this(speakers, handRaiseQueue, moderators, hostMuted, pendingInvites, null, null);
    }

    public StageState(List<UUID> speakers, List<UUID> handRaiseQueue,
                      @Nullable List<UUID> moderators, @Nullable List<UUID> hostMuted,
                      @Nullable List<UUID> pendingInvites,
                      @Nullable List<StageInviteInfo> pendingInviteDetails) {
        this(speakers, handRaiseQueue, moderators, hostMuted, pendingInvites, pendingInviteDetails, null);
    }
}