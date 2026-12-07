package com.sadafm.livecommunication.room.domain;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

@MappedEntity("room_mutation_outbox")
public record RoomMutationOutboxEntry(
        @Id @GeneratedValue Long id,
        UUID roomId,
        String operation,
        @Nullable UUID formerHostId,
        @Nullable UUID targetUserId,
        @Nullable Integer previousMaxStageSeats,
        @Nullable Boolean hostExitAbrupt,
        @Nullable Boolean targetWasOnStage,
        @Nullable Long targetSeatJoinedAtMillis,
        int attempts,
        Instant nextAttemptAt,
        @Nullable Instant lockedUntil,
        @Nullable String lastError,
        @DateCreated Instant createdAt) {

    public static RoomMutationOutboxEntry pending(UUID roomId, String operation,
                                                  @Nullable UUID formerHostId, @Nullable UUID targetUserId,
                                                  @Nullable Integer previousMaxStageSeats, Instant now) {
        return new RoomMutationOutboxEntry(null, roomId, operation, formerHostId, targetUserId, previousMaxStageSeats,
                null, null, null, 0, now, null, null, null);
    }

    public static RoomMutationOutboxEntry hostExit(UUID roomId, UUID formerHostId, UUID targetUserId,
                                                   boolean abrupt, boolean targetWasOnStage,
                                                   long targetSeatJoinedAtMillis, Instant now) {
        return new RoomMutationOutboxEntry(null, roomId, RoomMutationOperation.HOST_EXIT.name(), formerHostId, targetUserId,
                null, abrupt, targetWasOnStage, targetSeatJoinedAtMillis, 0, now, null, null, null);
    }
}
