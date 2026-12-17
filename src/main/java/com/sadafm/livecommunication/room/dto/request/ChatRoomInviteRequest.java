package com.sadafm.livecommunication.room.dto.request;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

@Serdeable.Deserializable
public record ChatRoomInviteRequest(@NotNull UUID targetUserId, @NotNull UUID conversationId,
                                    @NotNull UUID clientMessageId) {}
