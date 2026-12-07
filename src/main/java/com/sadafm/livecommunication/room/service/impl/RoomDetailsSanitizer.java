package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.core.annotation.Nullable;

final class RoomDetailsSanitizer {

    private RoomDetailsSanitizer() {
    }

    static String requiredTitle(String raw) {
        String cleaned = TextSanitizer.cleanSingleLine(raw);
        if (cleaned == null || cleaned.isEmpty()) {
            throw ProblemType.INVALID_INPUT.because("Room title must contain visible characters");
        }
        return cleaned;
    }

    @Nullable
    static String optionalTopic(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = TextSanitizer.cleanSingleLine(raw);
        if (!raw.isEmpty() && (cleaned == null || cleaned.isEmpty())) {
            throw ProblemType.INVALID_INPUT.because("Room topic must contain visible characters or be empty");
        }
        return cleaned;
    }
}
