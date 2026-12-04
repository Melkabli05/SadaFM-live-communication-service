package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.response.OpenTriviaResponse;
import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.Mode;
import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse.Suggestion;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.cache.annotation.Cacheable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Singleton
@RequiredArgsConstructor
public class OpenTriviaSuggestionProvider {
    private static final String SOURCE_URL = "https://opentdb.com/api_config.php";
    private static final String ATTRIBUTION = "Open Trivia DB · CC BY-SA 4.0";
    private final OpenTriviaClient client;

    @Cacheable(value = "engagement-open-trivia", atomic = true)
    public List<Suggestion> find() {
        OpenTriviaResponse response = client.questions(5, "multiple", "url3986");
        if (response.responseCode() != 0) {
            throw new IllegalStateException("Open Trivia DB returned response code " + response.responseCode());
        }
        if (response.results() == null) return List.of();

        List<Suggestion> suggestions = new ArrayList<>();
        for (OpenTriviaResponse.Question question : response.results()) {
            if (question.question() == null) continue;
            String decoded = URLDecoder.decode(question.question(), StandardCharsets.UTF_8);
            String text = TextSanitizer.cleanSingleLineWithinLimit("Answer and explain: " + decoded, 200);
            if (text == null) continue;
            suggestions.add(new Suggestion("open-trivia-" + suggestions.size(), Mode.HOT_SEAT, text,
                    ContentProvider.OPEN_TRIVIA_DB, SOURCE_URL, ATTRIBUTION, null, null));
            if (suggestions.size() == 2) break;
        }
        return List.copyOf(suggestions);
    }
}
