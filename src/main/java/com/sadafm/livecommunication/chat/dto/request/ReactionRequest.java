package com.sadafm.livecommunication.chat.dto.request;

import com.sadafm.livecommunication.chat.domain.Reaction;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

@Serdeable.Deserializable
public record ReactionRequest(@NotNull Reaction reaction) {
}
