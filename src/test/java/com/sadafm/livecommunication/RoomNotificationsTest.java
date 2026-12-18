package com.sadafm.livecommunication;

import com.sadafm.livecommunication.notification.domain.NotificationDispatchPayload;
import com.sadafm.livecommunication.notification.domain.NotificationType;
import com.sadafm.livecommunication.notification.integration.NotificationDispatchClient;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.support.ApiTestBase;
import com.sadafm.livecommunication.support.FakeAuth0;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpRequest;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomNotificationsTest extends ApiTestBase {

    @Singleton
    @Replaces(NotificationDispatchClient.class)
    static class RecordingDispatchClient implements NotificationDispatchClient {
        final List<NotificationDispatchPayload> dispatched = new CopyOnWriteArrayList<>();

        @Override
        public DispatchResult dispatch(NotificationDispatchPayload payload) {
            dispatched.add(payload);
            return result;
        }

        volatile DispatchResult result = new DispatchResult(1, false);

        @Override
        public List<UUID> inviteCandidates(CandidateRequest request) {
            return request.recipientIds().stream().filter(id("bob")::equals).toList();
        }
    }

    @Inject
    RecordingDispatchClient recordingClient;

    @Inject
    PresenceRepository presence;

    @Override
    public Map<String, String> getProperties() {
        Map<String, String> props = new HashMap<>(FakeAuth0.properties());
        props.put("notifications.internal-secret", "test-secret");
        return props;
    }

    @BeforeEach
    void resetDispatches() {
        recordingClient.dispatched.clear();
        recordingClient.result = new NotificationDispatchClient.DispatchResult(1, false);
    }

    @Test
    void pickerUsesEligibleRecipientsAndSuppressedInviteIsNotConfirmed() {
        String room = createRoom("alice", "Permissions", 4);
        presence.connected(uuid(room), id("alice"));
        var body = Map.of("recipientIds", List.of(id("alice"), id("bob"), id("carol")));
        var picker = "/api/v1/voice-rooms/" + room + "/invite-candidates";
        var eligible = http.retrieve(HttpRequest.POST(picker, body).bearerAuth(token("alice")),
                io.micronaut.core.type.Argument.listOf(UUID.class));
        assertEquals(List.of(id("bob")), eligible);

        recordingClient.result = new NotificationDispatchClient.DispatchResult(0, false);
        assertProblem(io.micronaut.http.HttpStatus.FORBIDDEN, "room-invitation-unavailable",
                () -> postJson(room, "/invites", "alice", Map.of("targetUserId", id("bob"))));

        recordingClient.result = new NotificationDispatchClient.DispatchResult(0, true);
        assertProblem(io.micronaut.http.HttpStatus.TOO_MANY_REQUESTS, "room-invitation-already-sent",
                () -> postJson(room, "/invites", "alice", Map.of("targetUserId", id("bob"))));
    }

    @Test
    void openingRoomDispatchesHostWentLiveAndDirectInviteDispatchesRoomInvite() {
        String roomId = createRoom("alice", "Arabic Coffee", 4);
        await("HOST_WENT_LIVE dispatched", 3000, () ->
                recordingClient.dispatched.stream().anyMatch(p -> p.type() == NotificationType.HOST_WENT_LIVE));

        join(roomId, "alice");
        presence.connected(uuid(roomId), id("alice"));
        http.exchange(HttpRequest.POST("/api/v1/voice-rooms/" + roomId + "/invites", Map.of("targetUserId", id("bob").toString()))
                .bearerAuth(token("alice")));

        await("ROOM_DIRECT_INVITE dispatched", 3000, () ->
                recordingClient.dispatched.stream().anyMatch(p -> p.type() == NotificationType.ROOM_DIRECT_INVITE));
        var invite = recordingClient.dispatched.stream()
                .filter(p -> p.type() == NotificationType.ROOM_DIRECT_INVITE)
                .findFirst()
                .orElseThrow();
        assertEquals(List.of(id("bob")), invite.recipientIds());
        assertEquals(uuid(roomId), invite.referenceId());
    }

    @Test
    void stageInvitesAndHandRaiseApprovalsUseTargetedLiveKitOnlyAndNeverPersist() {
        String roomId = createRoom("alice", "Targeted LiveKit", 4);
        join(roomId, "alice");
        join(roomId, "bob");
        join(roomId, "carol");

        await("HOST_WENT_LIVE dispatched", 3000, () -> !recordingClient.dispatched.isEmpty());
        recordingClient.dispatched.clear();

        // Stage invite -> targeted LiveKit sendData, 0 HTTP dispatches
        http.exchange(HttpRequest.POST("/api/v1/voice-rooms/" + roomId + "/stage/invite/" + id("bob"), "")
                .bearerAuth(token("alice")));
        assertTrue(gateway.targetedEvents.stream()
                .anyMatch(e -> e.type() == RoomEventType.STAGE_INVITED && id("bob").equals(e.targetUserId())));

        // Hand raise approved (promote) -> targeted HAND_RAISE_APPROVED, 0 HTTP dispatches
        http.exchange(HttpRequest.POST("/api/v1/voice-rooms/" + roomId + "/stage/raise-hand", "")
                .bearerAuth(token("carol")));
        http.exchange(HttpRequest.POST("/api/v1/voice-rooms/" + roomId + "/stage/promote/" + id("carol"), "")
                .bearerAuth(token("alice")));
        assertTrue(gateway.targetedEvents.stream()
                .anyMatch(e -> e.type() == RoomEventType.HAND_RAISE_APPROVED && id("carol").equals(e.targetUserId())));

        assertEquals(0, recordingClient.dispatched.size(), "Ephemeral stage events must never dispatch persistent notifications");
    }

    @Test
    void commentMentionsAndRepliesDispatchOnlyWhenTargetLeftRoom() {
        String roomId = createRoom("alice", "Chat Mentions", 4);
        join(roomId, "alice");
        join(roomId, "bob");
        join(roomId, "carol");

        await("HOST_WENT_LIVE dispatched", 3000, () -> !recordingClient.dispatched.isEmpty());
        recordingClient.dispatched.clear();

        // Carol posts comment; bob is in room -> no persistent notification for mention
        Map<String, Object> carolComment = http.retrieve(HttpRequest.POST("/api/v1/voice-rooms/" + roomId + "/comments", Map.of(
                "type", "TEXT",
                "content", "Hi @bob",
                "mentions", List.of(Map.of("userId", id("bob").toString(), "displayName", "bob", "offset", 3, "length", 4))))
                .bearerAuth(token("carol")), MAP);
        assertTrue(recordingClient.dispatched.isEmpty());

        // Carol leaves room; alice replies to carol's comment and mentions offline bob -> both dispatch
        presence.remove(uuid(roomId), id("carol"));
        presence.remove(uuid(roomId), id("bob"));

        http.exchange(HttpRequest.POST("/api/v1/voice-rooms/" + roomId + "/comments", Map.of(
                "type", "TEXT",
                "content", "Hey @bob",
                "replyTo", carolComment.get("id"),
                "mentions", List.of(Map.of("userId", id("bob").toString(), "displayName", "bob", "offset", 4, "length", 4))))
                .bearerAuth(token("alice")));

        await("COMMENT_MENTION and COMMENT_REPLY dispatched", 3000, () ->
                recordingClient.dispatched.stream().anyMatch(p -> p.type() == NotificationType.COMMENT_MENTION)
                        && recordingClient.dispatched.stream().anyMatch(p -> p.type() == NotificationType.COMMENT_REPLY));
    }
}

