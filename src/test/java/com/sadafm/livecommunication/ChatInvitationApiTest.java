package com.sadafm.livecommunication;

import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.support.ApiTestBase;
import com.sadafm.livecommunication.support.FakeChatInvitationClient;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChatInvitationApiTest extends ApiTestBase {
    @Inject FakeChatInvitationClient invitations;
    @Inject PresenceRepository presence;

    @BeforeEach
    void resetInvitations() {
        invitations.requests.clear();
        invitations.status = HttpStatus.NO_CONTENT;
        invitations.problemType = null;
    }

    @Test
    void onlyActiveMembersCanDispatchAuthoritativeRoomMetadata() {
        String room = createRoom("host", "Language café", 6);
        presence.connected(uuid(room), id("host"));
        var thread = UUID.randomUUID();
        var clientId = UUID.randomUUID();
        var payload = Map.of("targetUserId", id("peer"), "conversationId", thread, "clientMessageId", clientId);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientResponseException.class,
                () -> postJson(room, "/chat-invites", "outsider", payload)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientResponseException.class,
                () -> postJson(room, "/chat-invites", "host",
                        Map.of("targetUserId", id("host"), "conversationId", thread, "clientMessageId", clientId))).getStatus());
        presence.ban(uuid(room), id("banned"));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientResponseException.class,
                () -> postJson(room, "/chat-invites", "host",
                        Map.of("targetUserId", id("banned"), "conversationId", thread, "clientMessageId", clientId))).getStatus());
        assertEquals(0, invitations.requests.size());

        assertEquals(HttpStatus.NO_CONTENT, postJson(room, "/chat-invites", "host", payload).status());
        var dispatched = invitations.requests.getFirst();
        assertEquals(id("host"), dispatched.senderId());
        assertEquals(id("peer"), dispatched.targetUserId());
        assertEquals(thread, dispatched.conversationId());
        assertEquals(clientId, dispatched.clientMessageId());
        assertEquals(uuid(room), dispatched.invitation().roomId());
        assertEquals("Language café", dispatched.invitation().title());
        assertEquals("en", dispatched.invitation().targetLanguage());

        invitations.status = HttpStatus.SERVICE_UNAVAILABLE;
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(HttpClientResponseException.class,
                () -> postJson(room, "/chat-invites", "host", payload)).getStatus());
        assertEquals(clientId, invitations.requests.getLast().clientMessageId());

        invitations.status = HttpStatus.TOO_MANY_REQUESTS;
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(HttpClientResponseException.class,
                () -> postJson(room, "/chat-invites", "host", payload)).getStatus());

        invitations.problemType = "urn:SadaFM:user:problem:room-invitation-already-sent";
        assertProblem(HttpStatus.TOO_MANY_REQUESTS, "room-invitation-already-sent",
                () -> postJson(room, "/chat-invites", "host", payload));
    }
}

