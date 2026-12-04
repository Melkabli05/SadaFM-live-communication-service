package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.response.TatoebaSentenceResponse;
import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.Mode;
import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse.Suggestion;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.cache.annotation.Cacheable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Singleton
@RequiredArgsConstructor
public class TatoebaSuggestionProvider {
    private static final String SOURCE_URL = "https://tatoeba.org/en/sentences/";
    private static final Map<String, String> TATOEBA_LANGUAGES = Map.ofEntries(
            Map.entry("en", "eng"), Map.entry("es", "spa"), Map.entry("fr", "fra"),
            Map.entry("ar", "ara"), Map.entry("ja", "jpn"), Map.entry("ko", "kor"),
            Map.entry("de", "deu"), Map.entry("pt", "por"), Map.entry("it", "ita"),
            Map.entry("zh", "cmn"), Map.entry("tr", "tur"), Map.entry("ru", "rus"),
            Map.entry("hi", "hin"), Map.entry("nl", "nld"), Map.entry("id", "ind"),
            Map.entry("pl", "pol"));
    private final TatoebaClient client;

    @Cacheable(value = "engagement-tatoeba", atomic = true)
    public List<Suggestion> find(String targetLanguage) {
        String language = toTatoebaLanguage(targetLanguage);
        if (language == null) return List.of();

        TatoebaSentenceResponse response = client.sentences(language, "no", "no", "random", 8);
        if (response.data() == null) return List.of();

        List<Suggestion> suggestions = new ArrayList<>();
        int hotSeatCount = 0;
        int storyCount = 0;
        for (TatoebaSentenceResponse.Sentence sentence : response.data()) {
            if (sentence.id() <= 0 || sentence.unapproved()) continue;
            String text = TextSanitizer.cleanSingleLineWithinLimit(sentence.text(), 140);
            String license = TextSanitizer.cleanSingleLineWithinLimit(sentence.license(), 40);
            String contributor = TextSanitizer.cleanSingleLineWithinLimit(sentence.owner(), 80);
            if (text == null || contributor == null || !"CC BY 2.0 FR".equals(license)) continue;

            String reference = Long.toString(sentence.id());
            String attribution = "Tatoeba · " + contributor + " · " + license;

            if (hotSeatCount < 2) {
                String prompt = TextSanitizer.cleanSingleLineWithinLimit(
                        "Say this in your own words: “" + text + "”", 200);
                if (prompt != null) {
                    suggestions.add(new Suggestion("tatoeba-" + reference + "-hot-seat", Mode.HOT_SEAT,
                            prompt, ContentProvider.TATOEBA, SOURCE_URL + reference, attribution, reference,
                            contributor));
                    hotSeatCount++;
                }
            }

            if (storyCount < 2) {
                String stem = TextSanitizer.cleanSingleLineWithinLimit(
                        "Continue after this: “" + text + "”", 160);
                if (stem != null) {
                    suggestions.add(new Suggestion("tatoeba-" + reference + "-story", Mode.FINISH_SENTENCE,
                            stem, ContentProvider.TATOEBA, SOURCE_URL + reference, attribution, reference,
                            contributor));
                    storyCount++;
                }
            }
            if (hotSeatCount == 2 && storyCount == 2) break;
        }
        return List.copyOf(suggestions);
    }

    private static String toTatoebaLanguage(String targetLanguage) {
        String language = targetLanguage == null ? "" : targetLanguage.strip().toLowerCase(Locale.ROOT);
        return TATOEBA_LANGUAGES.get(language);
    }
}
