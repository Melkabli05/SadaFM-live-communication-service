package com.sadafm.livecommunication.domain.model;

import com.sadafm.livecommunication.domain.enums.NotificationType;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

/** Payload sent internally to {@code user-service} via Micronaut declarative {@code @Client}. */
@Serdeable.Serializable
public record NotificationDispatchPayload(
        NotificationType type,
        UUID actorId,
        @Nullable String actorName,
        @Nullable String actorAvatar,
        @Nullable UUID referenceId,
        @Nullable String title,
        @Nullable String body,
        @Nullable List<UUID> recipientIds) {
}
