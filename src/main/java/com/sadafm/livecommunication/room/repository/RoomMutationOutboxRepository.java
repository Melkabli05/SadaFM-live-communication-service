package com.sadafm.livecommunication.room.repository;

import com.sadafm.livecommunication.room.domain.RoomMutationOutboxEntry;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface RoomMutationOutboxRepository extends CrudRepository<RoomMutationOutboxEntry, Long> {

    @Query(value = """
            UPDATE room_mutation_outbox AS outbox
            SET locked_until = CURRENT_TIMESTAMP + INTERVAL '5 minutes'
            WHERE outbox.id = (
                SELECT candidate.id
                FROM room_mutation_outbox AS candidate
                WHERE candidate.next_attempt_at <= CURRENT_TIMESTAMP
                  AND (candidate.locked_until IS NULL OR candidate.locked_until <= CURRENT_TIMESTAMP)
                  AND (CAST(:roomId AS UUID) IS NULL OR candidate.room_id = :roomId)
                  AND NOT EXISTS (
                      SELECT 1
                      FROM room_mutation_outbox AS earlier
                      WHERE earlier.room_id = candidate.room_id
                        AND earlier.id < candidate.id
                  )
                ORDER BY candidate.id
                FOR UPDATE SKIP LOCKED
                LIMIT 1
            )
            RETURNING outbox.id, outbox.room_id, outbox.operation, outbox.former_host_id, outbox.target_user_id,
                      outbox.previous_max_stage_seats, outbox.host_exit_abrupt, outbox.target_was_on_stage,
                      outbox.target_seat_joined_at_millis,
                      outbox.attempts, outbox.next_attempt_at, outbox.locked_until, outbox.last_error, outbox.created_at
            """, nativeQuery = true)
    Optional<RoomMutationOutboxEntry> claimNext(@Nullable UUID roomId);

    @Query(value = """
            UPDATE room_mutation_outbox
            SET attempts = attempts + 1,
                next_attempt_at = CURRENT_TIMESTAMP + make_interval(secs => :delaySeconds),
                locked_until = NULL,
                last_error = :errorType
            WHERE id = :id
            """, nativeQuery = true)
    int retry(long id, int delaySeconds, String errorType);
}
