package com.sadafm.livecommunication.chat.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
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
 * @param correctionStatus for {@code CORRECTION} comments, whether the corrected person accepted or dismissed the suggestion; absent on
 *                         other types and on corrections posted before resolutions existed (read those as {@code PENDING})
 * @param correctionForAuthorId for {@code CORRECTION} comments, who wrote the message being corrected, captured when the correction is
 *                              posted so they can still resolve it after the original falls out of the kept history; absent when the
 *                              original was already gone, and on older corrections (fall back to the {@code replyTo} author's comment)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Serdeable
public record RoomComment(UUID id, UUID authorId, CommentType type, String content, @Nullable String correctedContent,
                          @Nullable UUID replyTo, Instant createdAt, @Nullable Instant pinnedAt, @Nullable String tip,
                          @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<CommentMention> mentions,
                          @Nullable Integer width, @Nullable Integer height,
                          @Nullable CorrectionStatus correctionStatus, @Nullable UUID correctionForAuthorId) {

    public RoomComment {
        mentions = mentions == null || mentions.isEmpty() ? null : List.copyOf(mentions);
    }

    public RoomComment(UUID id, UUID authorId, CommentType type, String content, @Nullable String correctedContent,
                       @Nullable UUID replyTo, Instant createdAt, @Nullable Instant pinnedAt) {
        this(id, authorId, type, content, correctedContent, replyTo, createdAt, pinnedAt, null, null, null, null, null, null);
    }

    public RoomComment(UUID id, UUID authorId, CommentType type, String content, @Nullable String correctedContent,
                       @Nullable UUID replyTo, Instant createdAt, @Nullable Instant pinnedAt, @Nullable String tip) {
        this(id, authorId, type, content, correctedContent, replyTo, createdAt, pinnedAt, tip, null, null, null, null, null);
    }

    public RoomComment withPinnedAt(@Nullable Instant newPinnedAt) {
        return new RoomComment(id, authorId, type, content, correctedContent, replyTo, createdAt, newPinnedAt, tip, mentions,
                width, height, correctionStatus, correctionForAuthorId);
    }

    public RoomComment withCorrectionStatus(CorrectionStatus newStatus) {
        return new RoomComment(id, authorId, type, content, correctedContent, replyTo, createdAt, pinnedAt, tip, mentions,
                width, height, newStatus, correctionForAuthorId);
    }
}
