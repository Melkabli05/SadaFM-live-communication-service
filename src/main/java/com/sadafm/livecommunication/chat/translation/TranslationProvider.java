package com.sadafm.livecommunication.chat.translation;

import io.micronaut.core.annotation.Nullable;

import java.util.Optional;

/**
 * The seam a real translation engine plugs into. No provider or API key is configured today, so the only bean is
 * {@link UnavailableTranslationProvider} and every request answers {@code UNAVAILABLE}. Adding a provider means implementing this
 * interface as a {@code @Singleton} that replaces the unavailable one (for example with Micronaut's {@code @Replaces}) and reading its
 * credentials from configuration — the endpoint, contract and clients do not change. A provider must not be called with text longer than a
 * comment (500 chars) and should time out rather than hold the request open.
 */
public interface TranslationProvider {

    /** Whether this provider can actually translate right now (configured, keyed, reachable as far as it knows). */
    boolean available();

    /**
     * Translates {@code text} into {@code targetLanguage} (BCP 47), detecting the source language. Empty when it cannot — the caller
     * turns that into the same {@code UNAVAILABLE} answer as having no provider, never an error shown to the reader.
     */
    Optional<Translation> translate(String text, String targetLanguage);

    record Translation(String text, @Nullable String detectedSourceLanguage) {
    }
}
