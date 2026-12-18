package com.sadafm.livecommunication.notification.service.impl;

import com.sadafm.livecommunication.notification.domain.NotificationDispatchPayload;
import com.sadafm.livecommunication.notification.domain.NotificationType;
import com.sadafm.livecommunication.notification.integration.NotificationDispatchClient;
import com.sadafm.livecommunication.notification.service.RoomNotificationService;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.shared.observability.BusinessMetrics;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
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
    private final BusinessMetrics metrics;

    RoomNotificationServiceImpl(
            NotificationDispatchClient dispatchClient,
            BusinessMetrics metrics,
            @Value("${notifications.internal-secret:}") String internalSecret) {
        this.dispatchClient = dispatchClient;
        this.metrics = metrics;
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
    public void notifyRoomDirectInvite(
            UUID actorId, UUID targetUserId, UUID roomId, String roomTitle, @Nullable ParticipantPreview actorPreview) {
        if (actorId.equals(targetUserId)) return;
        requireDispatchConfigured();
        var payload = payload(NotificationType.ROOM_DIRECT_INVITE, actorId, actorPreview,
                "Someone", " invited you to a room", roomId, roomTitle, List.of(targetUserId));
        NotificationDispatchClient.DispatchResult result;
        try {
            result = dispatchClient.dispatch(payload);
        } catch (RuntimeException error) {
            metrics.notificationDispatched(payload.type().name(), "failed");
            log.warn("Room invitation could not be confirmed", error);
            throw ProblemType.ROOM_INVITATION_UNCONFIRMED.because("Couldn't confirm the invitation. Try again.");
        }
        if (result == null) {
            metrics.notificationDispatched(payload.type().name(), "failed");
            throw ProblemType.ROOM_INVITATION_UNCONFIRMED.because("Couldn't confirm the invitation. Try again.");
        }
        if (result.delivered() > 0) {
            metrics.notificationDispatched(payload.type().name(), "sent");
            return;
        }
        if (result.deduplicated()) {
            metrics.notificationDispatched(payload.type().name(), "deduplicated");
            throw ProblemType.ROOM_INVITATION_ALREADY_SENT.because("An invitation already exists for this room");
        }
        metrics.notificationDispatched(payload.type().name(), "skipped");
        throw ProblemType.ROOM_INVITATION_UNAVAILABLE.because("Can't invite this person");
    }

    @Override
    public List<UUID> roomInviteCandidates(UUID actorId, UUID roomId, List<UUID> recipientIds) {
        if (recipientIds.isEmpty()) return List.of();
        requireDispatchConfigured();
        try {
            return dispatchClient.inviteCandidates(new NotificationDispatchClient.CandidateRequest(actorId, roomId, recipientIds));
        } catch (RuntimeException error) {
            log.warn("Room invitation candidates could not be checked", error);
            throw ProblemType.ROOM_INVITATION_UNCONFIRMED.because("Couldn't check who can be invited. Try again.");
        }
    }

    private void requireDispatchConfigured() {
        if (internalSecret == null || internalSecret.isBlank()) {
            throw ProblemType.ROOM_INVITATION_UNCONFIRMED.because("Room invitations are unavailable. Try again.");
        }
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
        send(payload(type, actorId, preview, defaultActorLabel, titleSuffix, roomId, body, recipientIds));
    }

    private static NotificationDispatchPayload payload(
            NotificationType type, UUID actorId, @Nullable ParticipantPreview preview,
            String defaultActorLabel, String titleSuffix, UUID roomId, @Nullable String body,
            @Nullable List<UUID> recipientIds) {
        String actorName = preview == null ? null : TextSanitizer.stripToLength(preview.displayName(), 100);
        String actorAvatar = preview == null ? null : TextSanitizer.stripToLength(preview.avatarUrl(), 256);
        String actorLabel = actorName != null ? actorName : defaultActorLabel;
        return new NotificationDispatchPayload(
                type,
                actorId,
                actorName,
                actorAvatar,
                roomId,
                TextSanitizer.stripToLength(actorLabel + titleSuffix, 120),
                TextSanitizer.stripToLength(body, 280),
                recipientIds);
    }

    private void send(NotificationDispatchPayload payload) {
        if (internalSecret == null || internalSecret.isBlank()) {
            metrics.notificationDispatched(payload.type().name(), "skipped");
            log.debug("Skipping {} notification dispatch because notifications.internal-secret is not configured", payload.type());
            return;
        }
        try {
            dispatchClient.dispatch(payload);
            metrics.notificationDispatched(payload.type().name(), "sent");
        } catch (RuntimeException e) {
            metrics.notificationDispatched(payload.type().name(), "failed");
            log.warn("Failed to dispatch {} notification for actor {}", payload.type(), payload.actorId(), e);
        }
    }
}

