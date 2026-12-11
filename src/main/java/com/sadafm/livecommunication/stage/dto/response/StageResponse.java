package com.sadafm.livecommunication.stage.dto.response;

import com.sadafm.livecommunication.stage.domain.StageInviteInfo;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Serdeable.Serializable
public record StageResponse(
        List<UUID> speakers,
        List<UUID> handRaiseQueue,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> hostMuted,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> pendingInvites,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<StageInviteInfo> pendingInviteDetails,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<QueueEntryResponse> queue) {

    public StageResponse(List<UUID> speakers, List<UUID> handRaiseQueue,
                         @Nullable List<UUID> hostMuted, @Nullable List<UUID> pendingInvites,
                         @Nullable List<StageInviteInfo> pendingInviteDetails) {
        this(speakers, handRaiseQueue, hostMuted, pendingInvites, pendingInviteDetails, null);
    }
}