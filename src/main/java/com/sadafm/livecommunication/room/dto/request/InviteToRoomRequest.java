package com.sadafm.livecommunication.room.dto.request;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** Request body to invite a user directly into an active voice room. */
@Serdeable.Deserializable
public record InviteToRoomRequest(@NotNull UUID targetUserId) {
}
