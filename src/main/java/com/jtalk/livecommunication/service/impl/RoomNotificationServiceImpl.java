package com.sadafm.livecommunication.service.impl;

import com.sadafm.livecommunication.domain.enums.NotificationType;
import com.sadafm.livecommunication.domain.model.NotificationDispatchPayload;
import com.sadafm.livecommunication.domain.model.ParticipantPreview;
import com.sadafm.livecommunication.integration.NotificationDispatchClient;
import com.sadafm.livecommunication.service.RoomNotificationService;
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
        String actorName = actorName(hostPreview);
        String title = clamp((actorName != null ? actorName : "A host") + " went live", 120);
        String body = clamp(targetLanguage != null && !targetLanguage.isBlank()
                ? roomTitle + " (" + targetLanguage + ")"
                : roomTitle, 280);
        send(new NotificationDispatchPayload(
                NotificationType.HOST_WENT_LIVE,
                hostId,
                actorName,
                actorAvatar(hostPreview),
                roomId,
                title,
                body,
                null));
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void notifyRoomDirectInvite(
            UUID actorId, UUID targetUserId, UUID roomId, String roomTitle, @Nullable ParticipantPreview actorPreview) {
        if (actorId.equals(targetUserId)) {
            return;
        }
        String actorName = actorName(actorPreview);
        String title = clamp((actorName != null ? actorName : "Someone") + " invited you to a room", 120);
        send(new NotificationDispatchPayload(
                NotificationType.ROOM_DIRECT_INVITE,
                actorId,
                actorName,
                actorAvatar(actorPreview),
                roomId,
                title,
                clamp(roomTitle, 280),
                List.of(targetUserId)));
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
        String actorName = actorName(actorPreview);
        String title = clamp((actorName != null ? actorName : "Someone") + " mentioned you in " + roomTitle, 120);
        send(new NotificationDispatchPayload(
                NotificationType.COMMENT_MENTION,
                actorId,
                actorName,
                actorAvatar(actorPreview),
                roomId,
                title,
                clamp(commentPreview, 280),
                recipients));
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void notifyCommentReply(
            UUID actorId, UUID targetUserId, UUID roomId, String roomTitle, String commentPreview,
            @Nullable ParticipantPreview actorPreview) {
        if (actorId.equals(targetUserId)) {
            return;
        }
        String actorName = actorName(actorPreview);
        String title = clamp((actorName != null ? actorName : "Someone") + " replied in " + roomTitle, 120);
        send(new NotificationDispatchPayload(
                NotificationType.COMMENT_REPLY,
                actorId,
                actorName,
                actorAvatar(actorPreview),
                roomId,
                title,
                clamp(commentPreview, 280),
                List.of(targetUserId)));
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
    private static String actorName(@Nullable ParticipantPreview preview) {
        return preview == null ? null : clamp(preview.displayName(), 100);
    }

    @Nullable
    private static String actorAvatar(@Nullable ParticipantPreview preview) {
        return preview == null ? null : clamp(preview.avatarUrl(), 256);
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
