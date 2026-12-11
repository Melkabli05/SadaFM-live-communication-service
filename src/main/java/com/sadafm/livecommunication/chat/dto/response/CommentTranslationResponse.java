package com.sadafm.livecommunication.chat.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

/**
 * One comment translated for one person. Translation is a private, per-reader view: it is never stored on the comment and never broadcast.
 * {@code status} is {@code TRANSLATED} with {@code translatedText} set, or {@code UNAVAILABLE} when no translation provider is configured
 * (the current deployment) — clients show a quiet "translation isn't available yet" state instead of an error.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Serdeable
public record CommentTranslationResponse(UUID commentId, Status status, String targetLanguage,
                                         @Nullable String translatedText, @Nullable String detectedSourceLanguage) {

    public enum Status {
        TRANSLATED,
        UNAVAILABLE
    }

    public static CommentTranslationResponse unavailable(UUID commentId, String targetLanguage) {
        return new CommentTranslationResponse(commentId, Status.UNAVAILABLE, targetLanguage, null, null);
    }
}
