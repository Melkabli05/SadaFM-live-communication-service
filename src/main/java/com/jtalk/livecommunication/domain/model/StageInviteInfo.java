package com.sadafm.livecommunication.domain.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Serdeable
public record StageInviteInfo(
        UUID inviteId,
        UUID userId,
        @Nullable UUID inviterId,
        Instant expiresAt) {}