package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.Mode;
import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse.Suggestion;
import com.sadafm.livecommunication.room.dto.response.WikipediaSummaryResponse;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.cache.annotation.Cacheable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Singleton
@RequiredArgsConstructor
public class WikipediaSuggestionProvider {
    private static final String ATTRIBUTION = "Wikipedia · CC BY-SA 4.0";
    private final WikipediaClient client;

    @Cacheable(value = "engagement-wikipedia", atomic = true)
    public List<Suggestion> find() {
        WikipediaSummaryResponse summary = client.randomSummary();
        String title = TextSanitizer.cleanSingleLineWithinLimit(summary.title(), 120);
        if (title == null) return List.of();

        String prompt = TextSanitizer.cleanSingleLineWithinLimit("What do you know about “" + title + "”?", 200);
        String page = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8);
        if (prompt == null) return List.of();

        return List.of(new Suggestion("wikipedia-" + page, Mode.HOT_SEAT, prompt, ContentProvider.WIKIPEDIA,
                "https://en.wikipedia.org/wiki/" + page, ATTRIBUTION, title, null));
    }
}
