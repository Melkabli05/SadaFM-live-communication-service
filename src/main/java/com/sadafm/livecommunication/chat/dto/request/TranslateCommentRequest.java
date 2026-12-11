package com.sadafm.livecommunication.chat.dto.request;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Translate one comment into {@code targetLanguage}, a BCP 47 tag such as {@code en}, {@code fr} or {@code pt-BR} — the caller's native
 * language as the client knows it. The comment's own text is read server-side, so clients cannot ask for arbitrary text to be translated.
 */
@Serdeable
public record TranslateCommentRequest(
        @NotBlank @Size(max = 35)
        @Pattern(regexp = "[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*", message = "must be a BCP 47 language tag")
        String targetLanguage) {
}
