package com.sadafm.livecommunication.notification.service.impl;

import com.sadafm.livecommunication.notification.domain.NotificationDispatchPayload;
import com.sadafm.livecommunication.notification.domain.NotificationType;
import com.sadafm.livecommunication.notification.integration.NotificationDispatchClient;
import com.sadafm.livecommunication.notification.service.RoomNotificationService;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.Async;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Singleton
@Slf4j
class RoomNotificationServiceImpl implements RoomNotificationService {

    private final NotificationDispatchClient dispatchClient;
    private final String internalSecret;

    RoomNotificationServiceImpl(
            NotificationDispatchClient dispatchClient,
            @Value("${notifications.internal-secret:}") String internalSecret) {
        this.dispatchClient = dispatchClient;
        this.internalSecret = internalSecret;
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void notifyHostWentLive(
            UUID hostId, UUID roomId, String roomTitle, @Nullable String targetLanguage, @Nullable ParticipantPreview hostPreview) {
        String body = targetLanguage != null && !targetLanguage.isBlank()
                ? roomTitle + " (" + targetLanguage + ")"
                : roomTitle;
        dispatch(NotificationType.HOST_WENT_LIVE, hostId, hostPreview, "A host", " went live", roomId, body, null);
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void notifyRoomDirectInvite(
            UUID actorId, UUID targetUserId, UUID roomId, String roomTitle, @Nullable ParticipantPreview actorPreview) {
        if (actorId.equals(targetUserId)) {
            return;
        }
        dispatch(
                NotificationType.ROOM_DIRECT_INVITE,
                actorId,
                actorPreview,
                "Someone",
                " invited you to a room",
                roomId,
                roomTitle,
                List.of(targetUserId));
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void notifyCommentMentions(
            UUID actorId, UUID roomId, String roomTitle, String commentPreview,
            Collection<UUID> offlineMentionedUserIds, @Nullable ParticipantPreview actorPreview) {
        List<UUID> recipients = offlineMentionedUserIds.stream()
                .filter(id -> id != null && !id.equals(actorId))
                .distinct()
                .toList();
        if (recipients.isEmpty()) {
            return;
        }
        dispatch(
                NotificationType.COMMENT_MENTION,
                actorId,
                actorPreview,
                "Someone",
                " mentioned you in " + roomTitle,
                roomId,
                commentPreview,
                recipients);
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void notifyCommentReply(
            UUID actorId, UUID targetUserId, UUID roomId, String roomTitle, String commentPreview,
            @Nullable ParticipantPreview actorPreview) {
        if (actorId.equals(targetUserId)) {
            return;
        }
        dispatch(
                NotificationType.COMMENT_REPLY,
                actorId,
                actorPreview,
                "Someone",
                " replied in " + roomTitle,
                roomId,
                commentPreview,
                List.of(targetUserId));
    }

    private void dispatch(
            NotificationType type,
            UUID actorId,
            @Nullable ParticipantPreview preview,
            String defaultActorLabel,
            String titleSuffix,
            UUID roomId,
            @Nullable String body,
            @Nullable List<UUID> recipientIds) {
        String actorName = preview == null ? null : clamp(preview.displayName(), 100);
        String actorAvatar = preview == null ? null : clamp(preview.avatarUrl(), 256);
        String actorLabel = actorName != null ? actorName : defaultActorLabel;
        send(new NotificationDispatchPayload(
                type,
                actorId,
                actorName,
                actorAvatar,
                roomId,
                clamp(actorLabel + titleSuffix, 120),
                clamp(body, 280),
                recipientIds));
    }

    private void send(NotificationDispatchPayload payload) {
        if (internalSecret == null || internalSecret.isBlank()) {
            log.debug("Skipping {} notification dispatch because notifications.internal-secret is not configured", payload.type());
            return;
        }
        try {
            dispatchClient.dispatch(payload);
        } catch (RuntimeException e) {
            log.warn("Failed to dispatch {} notification for actor {}", payload.type(), payload.actorId(), e);
        }
    }

    @Nullable
    private static String clamp(@Nullable String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
