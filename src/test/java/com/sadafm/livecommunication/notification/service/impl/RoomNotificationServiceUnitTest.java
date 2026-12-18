package com.sadafm.livecommunication.notification.service.impl;

import com.sadafm.livecommunication.notification.domain.NotificationDispatchPayload;
import com.sadafm.livecommunication.notification.domain.NotificationType;
import com.sadafm.livecommunication.notification.integration.NotificationDispatchClient;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.shared.observability.BusinessMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.zalando.problem.ThrowableProblem;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomNotificationServiceUnitTest {

    @Test
    void reportsAnAlreadyInvitedRecipientWithoutClaimingDelivery() {
        NotificationDispatchClient client = new NotificationDispatchClient() {
            @Override
            public DispatchResult dispatch(NotificationDispatchPayload payload) {
                return new DispatchResult(0, true);
            }

            @Override
            public List<UUID> inviteCandidates(CandidateRequest request) {
                return List.of();
            }
        };

        RoomNotificationServiceImpl service =
                new RoomNotificationServiceImpl(client, new BusinessMetrics(new SimpleMeterRegistry()), "secret");
        var rejection = assertThrows(ThrowableProblem.class, () ->
                service.notifyRoomDirectInvite(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Room", null));
        assertEquals(429, rejection.getStatus().getStatusCode());
    }

    @Test
    void formatsPayloadsAndSkipsSelfOrMissingSecret() {
        List<NotificationDispatchPayload> sent = new ArrayList<>();
        NotificationDispatchClient client = new NotificationDispatchClient() {
            @Override
            public DispatchResult dispatch(NotificationDispatchPayload payload) {
                sent.add(payload);
                return new DispatchResult(1, false);
            }

            @Override
            public List<UUID> inviteCandidates(CandidateRequest request) {
                return request.recipientIds();
            }
        };

        RoomNotificationServiceImpl unconfigured = new RoomNotificationServiceImpl(client, new BusinessMetrics(new SimpleMeterRegistry()), "");
        UUID hostId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        unconfigured.notifyHostWentLive(hostId, roomId, "Room", "en", null);
        assertTrue(sent.isEmpty());

        RoomNotificationServiceImpl configured = new RoomNotificationServiceImpl(client, new BusinessMetrics(new SimpleMeterRegistry()), "secret");
        ParticipantPreview preview = new ParticipantPreview(hostId, "Alice", "https://example.com/a.png", "en", true);
        configured.notifyHostWentLive(hostId, roomId, "English Chat", "en", preview);
        assertEquals(1, sent.size());
        assertEquals(NotificationType.HOST_WENT_LIVE, sent.getFirst().type());
        assertNull(sent.getFirst().recipientIds());

        // Self-invite is a no-op
        configured.notifyRoomDirectInvite(hostId, hostId, roomId, "English Chat", preview);
        assertEquals(1, sent.size());

        // Mention excludes author
        UUID other = UUID.randomUUID();
        configured.notifyCommentMentions(hostId, roomId, "English Chat", "hello", List.of(hostId, other), preview);
        assertEquals(2, sent.size());
        assertEquals(List.of(other), sent.get(1).recipientIds());
    }
}

