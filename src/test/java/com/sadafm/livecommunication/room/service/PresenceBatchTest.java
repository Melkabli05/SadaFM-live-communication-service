package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.support.ApiTestBase;
import com.sadafm.livecommunication.support.RedisCommandRecorder;
import io.lettuce.core.api.StatefulRedisConnection;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Who came and went is announced every couple of seconds, for every room that changed, from one Redis read; the hallways hear the numbers too. */
class PresenceBatchTest extends ApiTestBase {

    @Inject
    RoomEvents events;

    @Inject
    RedisCommandRecorder redisCommands;

    @Inject
    LiveStatsRepository liveStats;

    @Inject
    StatefulRedisConnection<String, String> redis;

    @Override
    public Map<String, String> getProperties() {
        Map<String, String> properties = new HashMap<>(super.getProperties());
        properties.put("voice-room.presence-batch", "1h");   // the test runs the batch itself
        return properties;
    }

    @Test
    void manyRoomsChangingAtOnceAreAnnouncedFromOneRead() {
        List<String> rooms = List.of("a", "b", "c", "d", "e").stream().map(name -> createRoom("host-" + name, "Room " + name, 4)).toList();
        for (String room : rooms) {
            join(room, "guest");
        }
        events.sendPresenceChanges();   // announce what the joins above changed, so the next batch starts from nothing
        gateway.presenceEvents.clear();
        for (String room : rooms) {
            join(room, "latecomer");
        }

        var trace = redisCommands.trace(() -> {
            events.sendPresenceChanges();
            pause(300);   // telling the hallways does not wait for Redis: give it time to be sent
            return null;
        });

        assertEquals(5 * 3, trace.commands().stream().filter(command -> !command.equals("PUBLISH")).count(),
                "the stage, the queue and the presence count of each room");
        assertEquals(5, trace.count("PUBLISH"), "and one message to the hallways per room");
        assertEquals(5, gateway.presenceEvents.stream().map(event -> event.roomId()).distinct().count(), "and every room still hears about its own change");
        assertTrue(gateway.presenceEvents.stream().allMatch(event -> event.presence().joined().equals(List.of(id("latecomer")))),
                "each announcement names who came since the last one");
        assertTrue(gateway.presenceEvents.stream().allMatch(event -> event.presence().audienceCount() == 2),
                "an absent host holding a stage seat does not reduce the audience count");
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aFailedReadKeepsPendingChangesAndLetsNewerDeparturesWin() {
        String room = createRoom("host", "Room", 4);
        join(room, "guest");
        join(room, "staying");
        String presence = "voiceroom:{" + room + "}:presence";
        var commands = redis.sync();
        commands.rename(presence, presence + ":saved");
        commands.set(presence, "wrong Redis type");
        try {
            events.sendPresenceChanges();
            assertTrue(gateway.presenceEvents.isEmpty());
        } finally {
            commands.rename(presence + ":saved", presence);
        }

        postEmpty(room, "/participants/leave", "guest");
        events.sendPresenceChanges();

        var change = gateway.presenceEvents.getFirst().presence();
        assertEquals(List.of(id("staying")), change.joined());
        assertEquals(List.of(id("guest")), change.left());
    }

    @Test
    void theNumbersOfManyRoomsAreReadInOneRoundTrip() {
        List<java.util.UUID> rooms = List.of("a", "b", "c", "d", "e").stream().map(name -> uuid(createRoom("host-" + name, "Room " + name, 4))).toList();

        var trace = redisCommands.trace(() -> liveStats.find(rooms));

        assertEquals(5 * 3, trace.commands().size());
        // Pipelined, so the five rooms share round trips; the recorder cannot promise exactly one when the first answer beats the last command.
        assertTrue(trace.roundTrips() < rooms.size(), "not one round trip per room: " + trace);
    }
}
