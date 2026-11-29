package com.sadafm.livecommunication.dto.request;

import com.sadafm.livecommunication.domain.enums.Reaction;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

@Serdeable.Deserializable
public record ReactionRequest(@NotNull Reaction reaction) {
}
