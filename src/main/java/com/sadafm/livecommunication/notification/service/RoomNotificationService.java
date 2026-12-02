package com.sadafm.livecommunication.notification.service;

import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.validation.Validated;
import jakarta.validation.constraints.NotNull;

import java.util.Collection;
import java.util.UUID;

/** Asynchronous best-effort producer of persistent notifications dispatched to {@code user-service}. */
@Validated
public interface RoomNotificationService {

    void notifyHostWentLive(
            @NotNull UUID hostId,
            @NotNull UUID roomId,
            @NotNull String roomTitle,
            @Nullable String targetLanguage,
            @Nullable ParticipantPreview hostPreview);

    void notifyRoomDirectInvite(
            @NotNull UUID actorId,
            @NotNull UUID targetUserId,
            @NotNull UUID roomId,
            @NotNull String roomTitle,
            @Nullable ParticipantPreview actorPreview);

    void notifyCommentMentions(
            @NotNull UUID actorId,
            @NotNull UUID roomId,
            @NotNull String roomTitle,
            @NotNull String commentPreview,
            @NotNull Collection<UUID> offlineMentionedUserIds,
            @Nullable ParticipantPreview actorPreview);

    void notifyCommentReply(
            @NotNull UUID actorId,
            @NotNull UUID targetUserId,
            @NotNull UUID roomId,
            @NotNull String roomTitle,
            @NotNull String commentPreview,
            @Nullable ParticipantPreview actorPreview);
}
