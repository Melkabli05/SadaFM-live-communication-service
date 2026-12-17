package com.sadafm.livecommunication.room.event;

import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

/** Internal invalidation; never serialized to the public room feed. */
@Serdeable
public record RoomAccessChanged(UUID roomId, UUID viewerId) {}
