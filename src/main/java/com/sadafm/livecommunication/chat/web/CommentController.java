package com.sadafm.livecommunication.chat.web;

import com.sadafm.livecommunication.chat.domain.ChatState;
import com.sadafm.livecommunication.chat.domain.RoomComment;
import com.sadafm.livecommunication.chat.dto.request.PinTopicRequest;
import com.sadafm.livecommunication.chat.dto.request.PostCommentRequest;
import com.sadafm.livecommunication.chat.dto.request.ReactionRequest;
import com.sadafm.livecommunication.chat.dto.request.ResolveCorrectionRequest;
import com.sadafm.livecommunication.chat.dto.request.TranslateCommentRequest;
import com.sadafm.livecommunication.chat.dto.response.CommentTranslationResponse;
import com.sadafm.livecommunication.chat.service.CommentService;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.validation.Validated;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Controller("/api/v1/voice-rooms/{roomId}/comments")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@Validated
@RequiredArgsConstructor
class CommentController {

    private final CommentService comments;

    /** The chat as the caller opens it: the last comments, oldest first, the pinned topic, and whether they are muted. */
    @Get
    ChatState chat(UUID roomId, @CurrentUser UUID userId) {
        return comments.chat(roomId, userId);
    }

    @Post
    @Status(HttpStatus.CREATED)
    RoomComment post(UUID roomId, @CurrentUser UUID userId, @Body @Valid PostCommentRequest request) {
        return comments.post(roomId, userId, request.type(), request.content(), request.correctedContent(),
                request.replyTo(), request.tip(), request.mentions(), request.width(), request.height());
    }

    /** Reacts to a comment, with the one reaction a person has to it: a different one replaces theirs. */
    @Put("/{commentId}/reaction")
    @Status(HttpStatus.NO_CONTENT)
    void react(UUID roomId, UUID commentId, @CurrentUser UUID userId, @Body @Valid ReactionRequest request) {
        comments.react(roomId, userId, commentId, request.reaction());
    }

    @Delete("/{commentId}/reaction")
    @Status(HttpStatus.NO_CONTENT)
    void unreact(UUID roomId, UUID commentId, @CurrentUser UUID userId) {
        comments.unreact(roomId, userId, commentId);
    }

    @Delete("/{commentId}")
    @Status(HttpStatus.NO_CONTENT)
    void delete(UUID roomId, UUID commentId, @CurrentUser UUID userId) {
        comments.delete(roomId, userId, commentId);
    }

    @Post("/mute/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void mute(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        comments.mute(roomId, userId, targetUserId);
    }

    @Delete("/mute/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void unmute(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        comments.unmute(roomId, userId, targetUserId);
    }

    @Put("/topic")
    @Status(HttpStatus.NO_CONTENT)
    void pinTopic(UUID roomId, @CurrentUser UUID userId, @Body @Valid PinTopicRequest request) {
        comments.pinTopic(roomId, userId, request.text());
    }

    @Delete("/topic")
    @Status(HttpStatus.NO_CONTENT)
    void clearTopic(UUID roomId, @CurrentUser UUID userId) {
        comments.clearTopic(roomId, userId);
    }

    @Put("/{commentId}/pin")
    @Status(HttpStatus.NO_CONTENT)
    void pinComment(UUID roomId, UUID commentId, @CurrentUser UUID userId) {
        comments.pinComment(roomId, userId, commentId);
    }

    @Delete("/{commentId}/pin")
    @Status(HttpStatus.NO_CONTENT)
    void unpinComment(UUID roomId, UUID commentId, @CurrentUser UUID userId) {
        comments.unpinComment(roomId, userId, commentId);
    }

    /** The corrected person's answer to a suggestion: {@code ACCEPTED} or {@code DISMISSED}. Only they may call this. */
    @Put("/{commentId}/correction-resolution")
    @Status(HttpStatus.NO_CONTENT)
    void resolveCorrection(UUID roomId, UUID commentId, @CurrentUser UUID userId,
                           @Body @Valid ResolveCorrectionRequest request) {
        comments.resolveCorrection(roomId, userId, commentId, request.status());
    }

    /**
     * This comment in the caller's language, for the caller only. Answers {@code UNAVAILABLE} (200) while no translation
     * provider is configured, so clients render a quiet unavailable state rather than an error.
     */
    @Post("/{commentId}/translation")
    CommentTranslationResponse translate(UUID roomId, UUID commentId, @CurrentUser UUID userId,
                                         @Body @Valid TranslateCommentRequest request) {
        return comments.translate(roomId, userId, commentId, request.targetLanguage());
    }
}