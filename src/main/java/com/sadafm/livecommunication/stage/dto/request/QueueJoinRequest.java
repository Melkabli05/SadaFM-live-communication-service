package com.sadafm.livecommunication.stage.dto.request;

import com.sadafm.livecommunication.room.domain.Engagement.SeatMode;
import com.sadafm.livecommunication.stage.domain.QueueEntry.Intent;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

/**
 * Optional body for raise-hand and micro-mic join. All fields optional for
 * backwards compatibility: no body = STANDARD seat, no intent, not shared.
 * Micro-mic join forces {@code requestedMode = MICRO_MIC} server-side.
 */
@Serdeable
public record QueueJoinRequest(
        @Nullable Intent intent,
        @Nullable SeatMode requestedMode,
        @Nullable Boolean shareIntent) {

    public SeatMode modeOrStandard() {
        return requestedMode == null ? SeatMode.STANDARD : requestedMode;
    }

    public boolean shareIntentOrFalse() {
        return Boolean.TRUE.equals(shareIntent);
    }
}
