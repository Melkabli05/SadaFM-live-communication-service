package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.ContentSource;
import com.sadafm.livecommunication.room.dto.response.TatoebaSentenceDetailResponse;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import io.micronaut.cache.annotation.Cacheable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.client.exceptions.HttpClientException;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

@Singleton
@RequiredArgsConstructor
public class TatoebaSourceVerifier {
    private static final String SENTENCE_URL = "https://tatoeba.org/en/sentences/";
    private static final String LICENSE = "CC BY 2.0 FR";
    private final TatoebaClient client;

    @Cacheable(value = "engagement-tatoeba-source", atomic = true)
    public ContentSource verify(long sentenceId) {
        TatoebaSentenceDetailResponse.Sentence sentence;
        try {
            sentence = client.sentence(sentenceId).data();
        } catch (HttpClientResponseException exception) {
            if (exception.getStatus() == HttpStatus.NOT_FOUND) {
                throw invalidSource();
            }
            throw unavailable();
        } catch (HttpClientException exception) {
            throw unavailable();
        }

        if (sentence == null || sentence.id() != sentenceId || sentence.unapproved()
                || sentence.owner() == null || !LICENSE.equals(sentence.license())) {
            throw invalidSource();
        }

        String owner = TextSanitizer.cleanSingleLineWithinLimit(sentence.owner(), 80);
        String license = TextSanitizer.cleanSingleLineWithinLimit(sentence.license(), 40);
        if (owner == null || !LICENSE.equals(license)) {
            throw invalidSource();
        }

        return new ContentSource(ContentProvider.TATOEBA, SENTENCE_URL + sentenceId,
                "Tatoeba · " + owner + " · " + license);
    }

    private static RuntimeException invalidSource() {
        return ProblemType.INVALID_INPUT.because("Tatoeba sentence is unavailable or cannot be attributed");
    }

    private static RuntimeException unavailable() {
        return ProblemType.CONTENT_SOURCE_UNAVAILABLE.because("Tatoeba could not verify the sentence attribution");
    }
}
