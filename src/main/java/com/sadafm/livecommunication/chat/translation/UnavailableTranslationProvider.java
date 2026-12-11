package com.sadafm.livecommunication.chat.translation;

import jakarta.inject.Singleton;

import java.util.Optional;

/** The provider until one is configured: translation requests succeed as a contract and answer {@code UNAVAILABLE}. */
@Singleton
class UnavailableTranslationProvider implements TranslationProvider {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public Optional<Translation> translate(String text, String targetLanguage) {
        return Optional.empty();
    }
}
