package com.sadafm.livecommunication;

import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.support.ApiTestBase;
import com.sadafm.livecommunication.support.FakeLiveKitGateway;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomParticipantSearchApiTest extends ApiTestBase {
    @Inject
    StatefulRedisConnection<String, String> redis;
    @Inject
    PresenceRepository presence;

    private final List<String> profileKeys = new ArrayList<>();

    @AfterEach
    void removeProfiles() {
        if (!profileKeys.isEmpty()) {
            redis.sync().del(profileKeys.toArray(String[]::new));
            profileKeys.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryOnlyExposesActiveMembersAndFindsAStageSpeakerByHandle() {
        String room = createRoom("search-host", "Room with mentions", 8);
        String otherRoom = createRoom("search-other-host", "Other room", 8);
        confirmMediaPresence(room, "search-host");
        join(room, "search-speaker");
        confirmMediaPresence(room, "search-speaker");
        postEmpty(room, "/stage/promote/" + id("search-speaker"), "search-host");
        seed(room, "search-speaker", "nora", "On stage", "ACTIVE", (double) Long.MAX_VALUE);
        seed(room, "search-listener", "hello", "Nora Listener", "ACTIVE", (double) Long.MAX_VALUE);
        seed(room, "search-hidden", "nora-hidden", "Nora hidden", "DEACTIVATED", (double) Long.MAX_VALUE);
        seed(room, "search-stale", "nora-stale", "Nora stale", "ACTIVE", 1);
        join(room, "search-left");
        seed(room, "search-left", "nora-left", "Nora left", "ACTIVE", (double) Long.MAX_VALUE);
        postEmpty(room, "/participants/leave", "search-left");
        join(room, "search-removed");
        seed(room, "search-removed", "nora-removed", "Nora removed", "ACTIVE", (double) Long.MAX_VALUE);
        delete(room, "/participants/" + id("search-removed"), "search-host");
        seed(otherRoom, "search-away", "nora-away", "Nora away", "ACTIVE", (double) Long.MAX_VALUE);

        // Read the joined snapshot after seeding the cache and confirming media presence.
        Map<String, Object> session = join(room, "search-host");
        var snapshot = (Map<String, Object>) session.get("snapshot");
        var speakers = (List<Map<String, Object>>) snapshot.get("speakers");
        assertTrue(speakers.stream().anyMatch(item -> item.get("userId").equals(id("search-speaker").toString())
                && "nora".equals(item.get("username"))));
        var browse = search(room, "");
        assertNull(browse.get("searchApplied"));
        assertFalse(items(browse).stream().anyMatch(item -> id("search-speaker").toString().equals(item.get("userId"))));
        assertNull(search(room, "?query=%20%20").get("searchApplied"));

        Map<String, Object> result = search(room, "?query=NoRA");
        assertEquals(true, result.get("searchApplied"));
        assertEquals(List.of(id("search-speaker").toString(), id("search-listener").toString()),
                items(result).stream().map(item -> item.get("userId")).toList());
        assertEquals("nora", items(result).getFirst().get("username"));
        assertEquals("SPEAKER", items(result).getFirst().get("role"));
        assertEquals("LISTENER", items(result).getLast().get("role"));

        assertProblem(HttpStatus.FORBIDDEN, "not-in-room", () ->
                http.exchange(HttpRequest.GET(path(room, "/participants/audience?query=nora")).bearerAuth(token("search-away"))));
        assertProblem(HttpStatus.FORBIDDEN, "not-in-room", () ->
                http.exchange(HttpRequest.GET(path(room, "/participants/audience?query=nora")).bearerAuth(token("search-left"))));
        assertProblem(HttpStatus.FORBIDDEN, "not-in-room", () ->
                http.exchange(HttpRequest.GET(path(room, "/participants/audience?query=nora")).bearerAuth(token("search-removed"))));
        assertProblem(HttpStatus.BAD_REQUEST, "invalid-input", () -> search(room, "?query=" + "a".repeat(65)));
    }

    @Test
    void searchUsesItsOwnPaginationAndMarksAnEmptyResult() {
        String room = createRoom("search-host", "Paged mentions", 8);
        for (int i = 0; i < 25; i++) {
            seed(room, "search-paged-" + i, "aya-" + i, "Aya", "ACTIVE", (double) Long.MAX_VALUE);
        }
        confirmMediaPresence(room, "search-host");
        var first = search(room, "?query=aya");
        assertEquals(true, first.get("searchApplied"));
        assertEquals(true, first.get("hasMoreAudience"));
        assertEquals(20, items(first).size());
        var second = search(room, "?query=aya&cursor=" + first.get("nextCursor"));
        assertEquals(true, second.get("searchApplied"));
        assertEquals(false, second.get("hasMoreAudience"));
        assertNull(second.get("nextCursor"));
        assertEquals(5, items(second).size());
        var firstIds = new HashSet<>(items(first).stream().map(item -> item.get("userId")).toList());
        assertTrue(items(second).stream().noneMatch(item -> firstIds.contains(item.get("userId"))));
        redis.sync().zrem(PresenceRepository.key(UUID.fromString(room)), first.get("nextCursor").toString());
        var expired = search(room, "?query=aya&cursor=" + first.get("nextCursor"));
        assertEquals(true, expired.get("searchApplied"));
        assertTrue(items(expired).isEmpty());
        assertEquals(false, expired.get("hasMoreAudience"));

        var empty = search(room, "?query=missing");
        assertEquals(true, empty.get("searchApplied"));
        assertTrue(items(empty).isEmpty());
    }

    // The fake LiveKit only issues tokens; emulate the participant_joined webhook's Redis membership.
    private void confirmMediaPresence(String room, String user) {
        gateway.connectedParticipants.add(new FakeLiveKitGateway.Removal(UUID.fromString(room), id(user)));
        presence.connected(UUID.fromString(room), id(user));
    }

    private void seed(String room, String testUser, String username, String displayName, String status, double lastSeen) {
        UUID user = id(testUser);
        String key = "user:profile:{" + user + "}";
        profileKeys.add(key);
        redis.sync().hset(key, Map.of("username", username, "displayName", displayName, "status", status));
        redis.sync().zadd(PresenceRepository.key(UUID.fromString(room)), lastSeen, user.toString());
    }

    private Map<String, Object> search(String room, String query) {
        return http.retrieve(HttpRequest.GET(path(room, "/participants/audience" + query))
                .bearerAuth(token("search-host")), MAP);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> response) {
        return (List<Map<String, Object>>) response.get("audiencePreview");
    }
}
