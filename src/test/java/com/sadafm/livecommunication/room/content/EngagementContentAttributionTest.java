package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests.SourceReference;
import com.sadafm.livecommunication.room.dto.response.TatoebaSentenceDetailResponse;
import com.sadafm.livecommunication.room.dto.response.TatoebaSentenceResponse;
import org.junit.jupiter.api.Test;
import org.zalando.problem.ThrowableProblem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EngagementContentAttributionTest {
    private final TatoebaClient client = new TatoebaClient() {
        @Override
        public TatoebaSentenceDetailResponse sentence(long id) {
            return new TatoebaSentenceDetailResponse(
                    new TatoebaSentenceDetailResponse.Sentence(id, "CC BY 2.0 FR", "verified-owner", false));
        }

        @Override
        public TatoebaSentenceResponse sentences(String lang, String unapproved, String orphan, String sort, int limit) {
            return new TatoebaSentenceResponse(java.util.List.of());
        }
    };
    private final EngagementContentAttribution attribution = new EngagementContentAttribution(
            new TatoebaSourceVerifier(client));

    @Test
    void createsAttributionsWithOnlyTrustedSourceHosts() {
        var tatoeba = attribution.from(new SourceReference(ContentProvider.TATOEBA, "12345"));
        var wikipedia = attribution.from(new SourceReference(ContentProvider.WIKIPEDIA, "A/B & C"));
        var trivia = attribution.from(new SourceReference(ContentProvider.OPEN_TRIVIA_DB, null));

        assertEquals("https://tatoeba.org/en/sentences/12345", tatoeba.url());
        assertEquals("Tatoeba · verified-owner · CC BY 2.0 FR", tatoeba.attribution());
        assertEquals("https://en.wikipedia.org/wiki/A%2FB_%26_C", wikipedia.url());
        assertEquals("https://opentdb.com/api_config.php", trivia.url());
    }

    @Test
    void rejectsMalformedSentenceIdsAndBlankWikipediaTitles() {
        assertThrows(ThrowableProblem.class, () -> attribution.from(
                new SourceReference(ContentProvider.TATOEBA, "123/../external")));
        assertThrows(ThrowableProblem.class, () -> attribution.from(
                new SourceReference(ContentProvider.WIKIPEDIA, "  ")));
    }
}
