package com.sadafm.livecommunication.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sadafm.livecommunication.domain.model.StageInviteInfo;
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
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<StageInviteInfo> pendingInviteDetails) {}