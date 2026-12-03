package com.sadafm.livecommunication.chat.dto.request;

import com.sadafm.livecommunication.chat.domain.CommentMention;
import com.sadafm.livecommunication.chat.domain.CommentType;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * A comment to post. A {@code CORRECTION} also needs {@code correctedContent}, what it should have been; a {@code TEXT} must not have one.
 * A {@code GIF} carries the media URL in {@code content} and, optionally, the feed rendition size so the chat can reserve space.
 *
 * @param replyTo the comment this answers, if any
 * @param width the GIF feed rendition width in pixels, GIF comments only; must be positive when present
 * @param height the GIF feed rendition height in pixels, GIF comments only; must be positive when present
 */
@Serdeable
public record PostCommentRequest(
        @NotNull CommentType type,
        @NotBlank @Size(max = 500) String content,
        @Nullable @Size(max = 500) String correctedContent,
        @Nullable UUID replyTo,
        @Nullable @Size(max = 200) String tip,
        @Nullable @Size(max = 10) List<@Valid CommentMention> mentions,
        @Nullable @Positive Integer width,
        @Nullable @Positive Integer height) {

    public PostCommentRequest(CommentType type, String content, @Nullable String correctedContent,
                              @Nullable UUID replyTo, @Nullable String tip) {
        this(type, content, correctedContent, replyTo, tip, null, null, null);
    }
}
