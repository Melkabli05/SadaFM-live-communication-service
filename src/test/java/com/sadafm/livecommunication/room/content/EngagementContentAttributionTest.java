package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests.SourceReference;
import org.junit.jupiter.api.Test;
import org.zalando.problem.ThrowableProblem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EngagementContentAttributionTest {
    private final EngagementContentAttribution attribution = new EngagementContentAttribution();

    @Test
    void createsAttributionsWithOnlyTrustedSourceHosts() {
        var tatoeba = attribution.from(new SourceReference(ContentProvider.TATOEBA, "12345",
                "verified-owner", "CC BY 2.0 FR", null));
        var wikipedia = attribution.from(new SourceReference(ContentProvider.WIKIPEDIA, "A/B & C", null, null, "fr"));
        var legacyWikipedia = attribution.from(new SourceReference(ContentProvider.WIKIPEDIA, "Old client", null, null, null));
        var trivia = attribution.from(new SourceReference(ContentProvider.OPEN_TRIVIA_DB, null, null, null, null));

        assertEquals("https://tatoeba.org/en/sentences/12345", tatoeba.url());
        assertEquals("Tatoeba · verified-owner · CC BY 2.0 FR", tatoeba.attribution());
        assertEquals("https://fr.wikipedia.org/wiki/A%2FB_%26_C", wikipedia.url());
        assertEquals("https://en.wikipedia.org/wiki/Old_client", legacyWikipedia.url());
        assertEquals("https://opentdb.com/api_config.php", trivia.url());
    }

    @Test
    void rejectsMalformedSentenceIdsAndBlankWikipediaTitles() {
        assertThrows(ThrowableProblem.class, () -> attribution.from(
                new SourceReference(ContentProvider.TATOEBA, "123/../external", "owner", "CC BY 2.0 FR", null)));
        assertThrows(ThrowableProblem.class, () -> attribution.from(
                new SourceReference(ContentProvider.WIKIPEDIA, "  ", null, null, "en")));
        assertThrows(ThrowableProblem.class, () -> attribution.from(
                new SourceReference(ContentProvider.TATOEBA, "12345", "owner", "CC BY-NC 4.0", null)));
        assertThrows(ThrowableProblem.class, () -> attribution.from(
                new SourceReference(ContentProvider.WIKIPEDIA, "Example", null, null, "evil.example")));
    }
}
