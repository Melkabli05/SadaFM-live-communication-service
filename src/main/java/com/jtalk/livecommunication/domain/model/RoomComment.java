package com.sadafm.livecommunication.domain.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sadafm.livecommunication.domain.enums.CommentType;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One comment in a room's chat. It carries who wrote it, not their name or picture: those live in the user service, and the clients look
 * them up as they do for everyone else in the room, so nothing about a person is stored with the comment.
 *
 * @param width the GIF feed rendition width in pixels, for GIF comments only (lets the chat reserve space and avoid layout shift)
 * @param height the GIF feed rendition height in pixels, for GIF comments only
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Serdeable
public record RoomComment(UUID id, UUID authorId, CommentType type, String content, @Nullable String correctedContent,
                          @Nullable UUID replyTo, Instant createdAt, @Nullable Instant pinnedAt, @Nullable String tip,
                          @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<CommentMention> mentions,
                          @Nullable Integer width, @Nullable Integer height) {

    public RoomComment {
        mentions = mentions == null || mentions.isEmpty() ? null : List.copyOf(mentions);
    }

    public RoomComment(UUID id, UUID authorId, CommentType type, String content, @Nullable String correctedContent,
                       @Nullable UUID replyTo, Instant createdAt, @Nullable Instant pinnedAt) {
        this(id, authorId, type, content, correctedContent, replyTo, createdAt, pinnedAt, null, null, null, null);
    }

    public RoomComment(UUID id, UUID authorId, CommentType type, String content, @Nullable String correctedContent,
                       @Nullable UUID replyTo, Instant createdAt, @Nullable Instant pinnedAt, @Nullable String tip) {
        this(id, authorId, type, content, correctedContent, replyTo, createdAt, pinnedAt, tip, null, null, null);
    }
}
