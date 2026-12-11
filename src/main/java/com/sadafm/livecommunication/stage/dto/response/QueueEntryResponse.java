package com.sadafm.livecommunication.stage.dto.response;

import com.sadafm.livecommunication.room.domain.Engagement.SeatMode;
import com.sadafm.livecommunication.stage.domain.QueueEntry;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

/** Wire form of {@link QueueEntry} inside StageResponse / join snapshot `queue`. */
@Serdeable
public record QueueEntryResponse(
        UUID userId,
        int position,
        @Nullable QueueEntry.Intent intent,
        SeatMode requestedMode,
        boolean shareIntent) {

    public static QueueEntryResponse from(QueueEntry entry, UUID viewerId, boolean viewerCanModerate) {
        QueueEntry visible = entry.visibleTo(viewerId, viewerCanModerate);
        return new QueueEntryResponse(
                visible.userId(), visible.position(), visible.intent(),
                visible.requestedMode(), visible.shareIntent());
    }
}
