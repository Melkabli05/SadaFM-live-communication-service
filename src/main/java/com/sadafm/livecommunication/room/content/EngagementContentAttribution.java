package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.ContentSource;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests.SourceReference;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Singleton
@RequiredArgsConstructor
public class EngagementContentAttribution {
    private static final String WIKIPEDIA_PAGE_URL = "https://en.wikipedia.org/wiki/";
    private static final String OPEN_TRIVIA_URL = "https://opentdb.com/api_config.php";
    private final TatoebaSourceVerifier tatoeba;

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
        return tatoeba.verify(Long.parseLong(id));
    }

    private static ContentSource wikipedia(SourceReference reference) {
        String title = TextSanitizer.cleanSingleLineWithinLimit(reference.reference(), 120);
        if (title == null) throw ProblemType.INVALID_INPUT.because("Wikipedia source reference is invalid");
        String page = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8);
        return new ContentSource(ContentProvider.WIKIPEDIA, WIKIPEDIA_PAGE_URL + page,
                "Wikipedia · CC BY-SA 4.0");
    }
}
