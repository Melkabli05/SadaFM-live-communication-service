package com.sadafm.livecommunication.domain.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Serdeable
public record CommentMention(
        @NotNull UUID userId,
        @Min(0) int offset,
        @Min(2) int length,
        @Nullable @Size(max = 60) String username,
        @Nullable @Size(max = 80) String displayName) {}