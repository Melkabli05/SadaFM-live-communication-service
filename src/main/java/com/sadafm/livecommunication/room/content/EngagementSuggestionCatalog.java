package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse;
import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse.Suggestion;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Singleton
@RequiredArgsConstructor
@Slf4j
public class EngagementSuggestionCatalog {
    private final TatoebaSuggestionProvider tatoeba;
    private final WikipediaSuggestionProvider wikipedia;
    private final OpenTriviaSuggestionProvider openTrivia;

    public EngagementSuggestionsResponse forLanguage(String targetLanguage) {
        List<Suggestion> suggestions = new ArrayList<>();
        addSuggestions(suggestions, "Tatoeba", () -> tatoeba.find(targetLanguage));
        if ("en".equals(targetLanguage)) {
            addSuggestions(suggestions, "Wikipedia", wikipedia::find);
            addSuggestions(suggestions, "Open Trivia DB", openTrivia::find);
        }
        suggestions.sort(Comparator.comparing(Suggestion::provider).thenComparing(Suggestion::mode));
        return new EngagementSuggestionsResponse(List.copyOf(suggestions));
    }

    private static void addSuggestions(List<Suggestion> target, String source, SuggestionLoader loader) {
        try {
            target.addAll(loader.load());
        } catch (RuntimeException exception) {
            log.warn("Engagement suggestions from {} are unavailable", source, exception);
        }
    }

    @FunctionalInterface
    private interface SuggestionLoader {
        List<Suggestion> load();
    }
}
