package com.sadafm.livecommunication.participant.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

@Serdeable
public record ParticipantPreview(UUID userId, @Nullable String displayName, @Nullable String avatarUrl,
                                 @Nullable String nativeLanguage, boolean isReconnecting,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String username,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ParticipantRole role) {
    public ParticipantPreview(UUID userId, @Nullable String displayName, @Nullable String avatarUrl,
                              @Nullable String nativeLanguage, boolean isReconnecting) {
        this(userId, displayName, avatarUrl, nativeLanguage, isReconnecting, null, null);
    }
}
