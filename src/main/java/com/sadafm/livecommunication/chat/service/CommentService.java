package com.sadafm.livecommunication.chat.service;

import com.sadafm.livecommunication.chat.domain.ChatState;
import com.sadafm.livecommunication.chat.domain.CommentMention;
import com.sadafm.livecommunication.chat.domain.CommentType;
import com.sadafm.livecommunication.chat.domain.CorrectionStatus;
import com.sadafm.livecommunication.chat.dto.response.CommentTranslationResponse;
import com.sadafm.livecommunication.chat.domain.Reaction;
import com.sadafm.livecommunication.chat.domain.RoomComment;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.core.annotation.Nullable;

import java.util.List;
import java.util.UUID;

/** A room's chat: comments and corrections from the people in it, a topic and the host's moderation. Kept in Redis, told to the room as events. */
public interface CommentService {

    /** The last comments, the pinned topic and whether this person is muted; the host also gets who is. Only for someone in the room: 403 {@code not-in-room}. */
    ChatState chat(@NonNull UUID roomId, @NonNull UUID userId);

    /**
     * Posts a comment as someone who is in the room (checked in the same Redis script that keeps the comment: one round trip). 400 {@code invalid-comment} for an empty one (once control characters are gone) or a
     * correction without its corrected phrase, 403 {@code not-in-room}, 403 {@code chat-muted}, 429 {@code commenting-too-fast}.
     */
    default RoomComment post(@NonNull UUID roomId, @NonNull UUID userId, @NonNull CommentType type, @NonNull String content,
                             @Nullable String correctedContent, @Nullable UUID replyTo) {
        return post(roomId, userId, type, content, correctedContent, replyTo, null, null, null, null);
    }

    default RoomComment post(@NonNull UUID roomId, @NonNull UUID userId, @NonNull CommentType type, @NonNull String content,
                             @Nullable String correctedContent, @Nullable UUID replyTo, @Nullable String tip) {
        return post(roomId, userId, type, content, correctedContent, replyTo, tip, null, null, null);
    }

    RoomComment post(@NonNull UUID roomId, @NonNull UUID userId, @NonNull CommentType type, @NonNull String content,
                     @Nullable String correctedContent, @Nullable UUID replyTo, @Nullable String tip,
                     @Nullable List<CommentMention> mentions, @Nullable Integer width, @Nullable Integer height);

    /**
     * Makes {@code reaction} this person's reaction to the comment, replacing the one they had (a person has one per comment); the room is told
     * with the change. Nothing happens, and nothing is told, if it already is their reaction. 404 {@code comment-not-found} when the comment is
     * gone, 403 {@code not-in-room}, 403 {@code chat-muted}, 429 {@code reacting-too-fast}.
     */
    void react(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID commentId, @NonNull Reaction reaction);

    /** Takes back the person's reaction to the comment, on the same terms; nothing happens if they had none. */
    void unreact(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID commentId);

    /** Host-only. Removes the comment for everyone; nothing happens if it is already gone. */
    void delete(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID commentId);

    /** Host-only. The person keeps their place in the room but cannot comment. The host cannot be muted: 422 {@code cannot-mute-host}. */
    void mute(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID targetUserId);

    /** Host-only. */
    void unmute(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID targetUserId);

    /** Host-only. Pins a topic at the top of the chat, replacing the one there. */
    void pinTopic(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull String topic);

    /** Host-only. */
    void clearTopic(@NonNull UUID roomId, @NonNull UUID hostId);

    /** Host-only. Pins a comment, marking it with the current timestamp. 404 {@code comment-not-found} if the comment is gone. */
    void pinComment(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID commentId);

    /** Host-only. Unpins a comment, clearing its pinned timestamp. 404 {@code comment-not-found} if the comment is gone. */
    void unpinComment(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID commentId);

    /**
     * The corrected person's answer to a suggestion ({@code ACCEPTED} or {@code DISMISSED}); the room is told with
     * {@code CORRECTION_RESOLVED}. Repeating the same answer is a no-op and tells nobody again. 400 {@code invalid-comment} for
     * {@code PENDING}, 404 {@code comment-not-found}, 422 {@code not-a-correction}, 403 {@code not-correction-author} for anyone but the
     * author of the corrected message, 409 {@code correction-already-resolved} for the opposite answer after resolving.
     */
    void resolveCorrection(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID commentId, @NonNull CorrectionStatus status);

    /**
     * This comment in {@code targetLanguage} (BCP 47), for this reader only: never stored, never broadcast. A correction translates its
     * corrected phrase. Answers {@code UNAVAILABLE} while no translation provider is configured. 403 {@code not-in-room},
     * 404 {@code comment-not-found}, 422 {@code comment-not-translatable} for a GIF.
     */
    CommentTranslationResponse translate(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID commentId,
                                         @NonNull String targetLanguage);
}