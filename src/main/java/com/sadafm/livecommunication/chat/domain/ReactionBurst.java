package com.sadafm.livecommunication.chat.domain;

import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

/** One reaction by one person, as clients receive it inside a {@code REACTIONS} event. */
@Serdeable
public record ReactionBurst(UUID userId, Reaction reaction) {
}
