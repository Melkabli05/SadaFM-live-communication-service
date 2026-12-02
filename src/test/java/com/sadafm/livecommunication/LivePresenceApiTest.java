package com.sadafm.livecommunication;

import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.integration.PresenceVisibilityClient;
import com.sadafm.livecommunication.support.ApiTestBase;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.http.HttpRequest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LivePresenceApiTest extends ApiTestBase {

    @Inject
    PresenceRepository presence;

    @MockBean(PresenceVisibilityClient.class)
    PresenceVisibilityClient visibility() {
        return ids -> ids.stream().filter(id -> !id.equals(id("private_guest"))).toList();
    }

    @Test
    void reportsSingleAndBatchLiveRoomPresence() {
        String roomId = createRoom("host", "Spanish Practice", 6);
        post(roomId, "/participants/join", "host");
        post(roomId, "/participants/join", "guest");
        post(roomId, "/participants/join", "private_guest");
        UUID room = UUID.fromString(roomId);
        for (String user : List.of("host", "guest", "private_guest")) {
            presence.connected(room, id(user));
        }

        Map<String, Object> hostPresence = http.retrieve(
                HttpRequest.GET("/api/v1/voice-rooms/presence/" + id("host")).bearerAuth(token("viewer")), MAP);
        assertEquals(id("host").toString(), hostPresence.get("userId"));
        assertTrue((Boolean) hostPresence.get("live"));
        assertEquals(roomId, hostPresence.get("roomId"));

        Map<String, Object> offlinePresence = http.retrieve(
                HttpRequest.GET("/api/v1/voice-rooms/presence/" + id("offline")).bearerAuth(token("viewer")), MAP);
        assertFalse((Boolean) offlinePresence.get("live"));
        assertNull(offlinePresence.get("roomId"));

        List<Map<String, Object>> batch = http.retrieve(
                HttpRequest.POST("/api/v1/voice-rooms/presence/batch",
                                Map.of("userIds", List.of(id("host"), id("guest"), id("offline"), id("private_guest"))))
                        .bearerAuth(token("viewer")),
                MAP_LIST);
        assertEquals(4, batch.size());
        assertTrue((Boolean) batch.get(0).get("live"));
        assertEquals(roomId, batch.get(0).get("roomId"));
        assertTrue((Boolean) batch.get(1).get("live"));
        assertEquals(roomId, batch.get(1).get("roomId"));
        assertFalse((Boolean) batch.get(2).get("live"));
        assertNull(batch.get(2).get("roomId"));
        assertFalse((Boolean) batch.get(3).get("live"));
        assertNull(batch.get(3).get("roomId"));

        postEmpty(roomId, "/participants/leave", "guest");
        Map<String, Object> afterLeave = http.retrieve(
                HttpRequest.GET("/api/v1/voice-rooms/presence/" + id("guest")).bearerAuth(token("viewer")), MAP);
        assertFalse((Boolean) afterLeave.get("live"));
        assertNull(afterLeave.get("roomId"));
    }
}
