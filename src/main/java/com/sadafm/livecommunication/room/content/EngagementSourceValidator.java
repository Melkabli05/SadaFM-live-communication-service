package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests.SourceReference;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.util.Set;

@Singleton
public class EngagementSourceValidator {
    private static final Set<String> WIKIPEDIA_LANGUAGES = Set.of(
            "ar", "de", "en", "es", "fr", "hi", "id", "it", "ja", "ko", "nl", "pl", "pt", "ru", "tr", "zh");

    public void validate(@Nullable SourceReference reference) {
        if (reference == null) return;

        switch (reference.provider()) {
            case TATOEBA -> validateTatoeba(reference);
            case WIKIPEDIA -> validateWikipedia(reference);
            case OPEN_TRIVIA_DB -> { }
        }
    }

    private static void validateTatoeba(SourceReference reference) {
        String id = reference.reference();
        String contributor = TextSanitizer.cleanSingleLineWithinLimit(reference.contributor(), 80);
        String license = TextSanitizer.cleanSingleLineWithinLimit(reference.license(), 40);
        if (id == null || !id.matches("[1-9][0-9]{0,11}")
                || contributor == null || !"CC BY 2.0 FR".equals(license)) {
            throw ProblemType.INVALID_INPUT.because("Content reference is invalid");
        }
    }

    private static void validateWikipedia(SourceReference reference) {
        String title = TextSanitizer.cleanSingleLineWithinLimit(reference.reference(), 120);
        String language = reference.language() == null ? "en" : reference.language();
        if (title == null || !WIKIPEDIA_LANGUAGES.contains(language)) {
            throw ProblemType.INVALID_INPUT.because("Content reference is invalid");
        }
    }
}
