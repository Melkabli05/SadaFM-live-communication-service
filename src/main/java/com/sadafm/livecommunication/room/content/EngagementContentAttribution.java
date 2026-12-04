package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.ContentSource;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests.SourceReference;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

@Singleton
public class EngagementContentAttribution {
    private static final String TATOEBA_SENTENCE_URL = "https://tatoeba.org/en/sentences/";
    private static final String WIKIPEDIA_PAGE_URL = "https://%s.wikipedia.org/wiki/";
    private static final String OPEN_TRIVIA_URL = "https://opentdb.com/api_config.php";
    private static final Set<String> WIKIPEDIA_LANGUAGES = Set.of(
            "ar", "de", "en", "es", "fr", "hi", "id", "it", "ja", "ko", "nl", "pl", "pt", "ru", "tr", "zh");

    @Nullable
    public ContentSource from(@Nullable SourceReference reference) {
        if (reference == null) return null;
        return switch (reference.provider()) {
            case TATOEBA -> tatoeba(reference);
            case WIKIPEDIA -> wikipedia(reference);
            case OPEN_TRIVIA_DB -> new ContentSource(ContentProvider.OPEN_TRIVIA_DB, OPEN_TRIVIA_URL,
                    "Open Trivia DB · CC BY-SA 4.0");
        };
    }

    private ContentSource tatoeba(SourceReference reference) {
        String id = reference.reference();
        if (id == null || !id.matches("[1-9][0-9]{0,11}")) {
            throw ProblemType.INVALID_INPUT.because("Tatoeba source reference is invalid");
        }
        String contributor = TextSanitizer.cleanSingleLineWithinLimit(reference.contributor(), 80);
        String license = TextSanitizer.cleanSingleLineWithinLimit(reference.license(), 40);
        if (contributor == null || !"CC BY 2.0 FR".equals(license)) {
            throw ProblemType.INVALID_INPUT.because("Tatoeba attribution is incomplete");
        }
        return new ContentSource(ContentProvider.TATOEBA, TATOEBA_SENTENCE_URL + id,
                "Tatoeba · " + contributor + " · " + license);
    }

    private static ContentSource wikipedia(SourceReference reference) {
        String title = TextSanitizer.cleanSingleLineWithinLimit(reference.reference(), 120);
        String language = reference.language() == null ? "en" : reference.language();
        if (title == null || language == null || !WIKIPEDIA_LANGUAGES.contains(language)) {
            throw ProblemType.INVALID_INPUT.because("Wikipedia source reference is invalid");
        }
        String page = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8);
        return new ContentSource(ContentProvider.WIKIPEDIA, WIKIPEDIA_PAGE_URL.formatted(language) + page,
                "Wikipedia · CC BY-SA 4.0");
    }
}
