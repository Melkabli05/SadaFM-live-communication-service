package com.sadafm.livecommunication.stage.domain;

import com.sadafm.livecommunication.room.domain.Engagement.SeatMode;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.core.annotation.Nullable;

import java.util.UUID;

/**
 * One hand-raise queue entry. Position and requested mode are public to the
 * room; {@code intent} is broadcast only when the queued user opted in
 * ({@code shareIntent}), or to the queued user and moderators.
 */
@Serdeable
public record QueueEntry(
        UUID userId,
        int position,
        @Nullable Intent intent,
        SeatMode requestedMode,
        boolean shareIntent) {

    public enum Intent { QUESTION, PRONUNCIATION, ONE_LINER }

    public QueueEntry {
        if (requestedMode == null) {
            requestedMode = SeatMode.STANDARD;
        }
    }

    /** Copy safe to send to {@code viewerId}; hides intent unless shared/own/moderator. */
    public QueueEntry visibleTo(UUID viewerId, boolean viewerCanModerate) {
        if (shareIntent || viewerCanModerate || userId.equals(viewerId)) {
            return this;
        }
        return new QueueEntry(userId, position, null, requestedMode, false);
    }
}
