package com.sadafm.livecommunication.dto.request;

import com.sadafm.livecommunication.domain.enums.CommentType;
import com.sadafm.livecommunication.domain.model.CommentMention;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * A comment to post. A {@code CORRECTION} also needs {@code correctedContent}, what it should have been; a {@code TEXT} must not have one.
 *
 * @param replyTo the comment this answers, if any
 */
@Serdeable
public record PostCommentRequest(
        @NotNull CommentType type,
        @NotBlank @Size(max = 500) String content,
        @Nullable @Size(max = 500) String correctedContent,
        @Nullable UUID replyTo,
        @Nullable @Size(max = 200) String tip,
        @Nullable @Size(max = 10) List<@Valid CommentMention> mentions) {

    public PostCommentRequest(CommentType type, String content, @Nullable String correctedContent,
                              @Nullable UUID replyTo, @Nullable String tip) {
        this(type, content, correctedContent, replyTo, tip, null);
    }
}