package com.sadafm.livecommunication;

import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.sadafm.livecommunication.support.ApiTestBase;
import com.sadafm.livecommunication.support.FakeLiveKitGateway.PermissionChange;
import com.sadafm.livecommunication.support.FakeLiveKitGateway.Removal;
import com.sadafm.livecommunication.support.FakeLiveKitGateway.SubscriptionChange;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Grace leases, LiveKit webhooks, stage moderation, kick and low-bandwidth mode. */
class RealtimeFeaturesApiTest extends ApiTestBase {

    private static final String API_KEY = "test-key";
    private static final String API_SECRET = "test-secret-test-secret-test-secret-0123";

    @Inject
    StatefulRedisConnection<String, String> redis;

    // ---- grace lease ------------------------------------------------------------------------------

    @Test
    void disconnectedSpeakerKeepsSeatUntilLeaseExpiresThenNextHandRaiserIsPromoted() {
        String roomId = createRoom("host", "Lease", 2);   // the host and one more speaker
        join(roomId, "host");
        seatSpeaker(roomId, "alice");
        join(roomId, "bob");
        postEmpty(roomId, "/stage/raise-hand", "bob");

        webhook("participant_left", roomId, "alice");

        // Within the lease: the seat is held and the participant list shows the reconnecting badge.
        assertTrue(speakers(roomId).contains(id("alice").toString()));
        assertEquals("RECONNECTING", statusOf(roomId, "alice"));

        // The lease expires (1s in tests) -> Redis keyspace event -> seat freed without auto-promoting bob.
        await("alice's seat freed after lease expired", 10_000, () -> !speakers(roomId).contains(id("alice").toString()));
        assertEquals(new HashSet<>(ids("host")), speakers(roomId));
        assertEquals(ids("bob"), getStage(roomId).get("handRaiseQueue"));
        assertFalse(getParticipants(roomId).stream().anyMatch(p -> id("alice").toString().equals(p.get("userId"))),
                "a speaker whose lease ran out is no longer in the room");
        assertTrue(gateway.events.stream().anyMatch(e -> e.type() == RoomEventType.STAGE_UPDATED), "the room is told the stage changed");
    }

    @Test
    void reconnectingWithinTheLeaseKeepsTheSeat() throws InterruptedException {
        String roomId = createRoom("host", "Reconnect", 3);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");

        webhook("participant_left", roomId, "alice");
        assertEquals("RECONNECTING", statusOf(roomId, "alice"));

        Map<String, Object> session = join(roomId, "alice");   // rejoining cancels the lease
        assertEquals(true, session.get("canPublishAudio"));
        Thread.sleep(2_000);   // longer than the lease would have lasted

        assertTrue(speakers(roomId).contains(id("alice").toString()));
        assertEquals("ACTIVE", statusOf(roomId, "alice"));
    }

    @Test
    void theHostsSeatIsNeverReclaimed() throws InterruptedException {
        String roomId = createRoom("host", "Host drops", 3);
        join(roomId, "host");

        webhook("participant_left", roomId, "host");
        Thread.sleep(2_000);

        assertTrue(speakers(roomId).contains(id("host").toString()));
        assertEquals(List.of(), getParticipants(roomId), "the host keeps the seat but is no longer in the room");
        assertEquals(true, join(roomId, "host").get("canPublishAudio"), "the host comes back with publish rights");
    }

    @Test
    void listenerLeavingViaWebhookIsRemovedImmediately() {
        String roomId = createRoom("host", "Listener leaves", 3);
        join(roomId, "host");
        join(roomId, "bob");

        webhook("participant_left", roomId, "bob");

        assertEquals(ids("host"), getParticipants(roomId).stream().map(p -> p.get("userId")).toList());
    }

    @Test
    void someoneWhoJoinedButNeverConnectedTheirMediaDropsOutWhileAConnectedOneStays() throws InterruptedException {
        String roomId = createRoom("host", "Presence", 3);
        join(roomId, "alice");
        join(roomId, "bob");
        webhook("participant_joined", roomId, "bob");
        assertEquals(2, getRoom(roomId).get("participantCount"));

        Thread.sleep(3_500);

        assertEquals(ids("bob"), getParticipants(roomId).stream().map(p -> p.get("userId")).toList());
        assertEquals(1, getRoom(roomId).get("participantCount"), "the room's count ignores the one who never connected too");
    }

    @Test
    void aListenerWhoseMediaConnectionComesBackIsPresentAgainWithoutJoiningAgain() {
        String roomId = createRoom("host", "Back again", 3);
        join(roomId, "bob");
        webhook("participant_joined", roomId, "bob");

        webhook("participant_left", roomId, "bob");
        assertEquals(List.of(), getParticipants(roomId));

        webhook("participant_joined", roomId, "bob");
        assertEquals(ids("bob"), getParticipants(roomId).stream().map(p -> p.get("userId")).toList());
        await("the net result to be announced", 5000, () -> gateway.presenceEvents.stream()
                .anyMatch(e -> e.presence().joined().contains(id("bob")) && !e.presence().left().contains(id("bob"))));
    }

    @Test
    void aConnectedConnectionIsNotForgottenWhenTheSameUserJoinsAgain() throws InterruptedException {
        String roomId = createRoom("host", "Rejoin", 3);
        join(roomId, "bob");
        webhook("participant_joined", roomId, "bob");

        join(roomId, "bob");
        Thread.sleep(3_500);

        assertEquals(ids("bob"), getParticipants(roomId).stream().map(p -> p.get("userId")).toList());
    }

    @Test
    void webhookWithBadSignatureIsRejected() {
        var request = HttpRequest.POST("/webhooks/livekit", "{\"event\":\"participant_left\"}")
                .contentType("application/webhook+json")
                .header("Authorization", "not-a-valid-jwt");
        var ex = assertThrows(HttpClientResponseException.class, () -> http.exchange(request));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
    }

    @Test
    void webhooksForRoomsOrUsersThatAreNotOursAreIgnored() {
        assertEquals(HttpStatus.OK, sendWebhook(
                "{\"event\":\"participant_left\",\"room\":{\"name\":\"not-a-voice-room\"},\"participant\":{\"identity\":\"" + id("x") + "\"}}"));
        assertEquals(HttpStatus.OK, sendWebhook(
                "{\"event\":\"participant_left\",\"room\":{\"name\":\"" + id("some-room") + "\"},\"participant\":{\"identity\":\"not-a-uuid\"}}"));
    }

    // ---- real-time events -------------------------------------------------------------------------

    @Test
    void uiStateChangesAreBroadcastToTheRoomSoClientsDoNotPoll() {
        String roomId = createRoom("host", "Events", 3);
        join(roomId, "host");
        join(roomId, "alice");
        join(roomId, "bob");

        postEmpty(roomId, "/stage/raise-hand", "bob");
        delete(roomId, "/stage/raise-hand", "bob");
        postEmpty(roomId, "/stage/promote/" + id("alice"), "host");
        webhook("participant_left", roomId, "alice");
        join(roomId, "alice");
        postEmpty(roomId, "/stage/leave", "alice");

        assertEquals(List.of(
                "HAND_RAISED:" + id("bob"), "HAND_LOWERED:" + id("bob"), "STAGE_UPDATED:" + id("alice"),
                "SPEAKER_RECONNECTING:" + id("alice"), "SPEAKER_RECONNECTED:" + id("alice"), "STAGE_UPDATED:null"),
                gateway.events.stream().map(e -> e.type() + ":" + e.targetUserId()).toList());
        assertTrue(gateway.events.stream().allMatch(e -> e.roomId().equals(uuid(roomId))));
    }

    @Test
    void stageEventsCarryTheNewStageSoClientsNeverRefetchIt() {
        String roomId = createRoom("host", "Carry state", 3);
        join(roomId, "host");
        join(roomId, "alice");
        join(roomId, "bob");

        postEmpty(roomId, "/stage/raise-hand", "bob");
        postEmpty(roomId, "/stage/promote/" + id("alice"), "host");

        var raised = gateway.events.get(0);
        var seated = gateway.events.get(1);
        assertEquals(List.of(id("host")), raised.stage().speakers());
        assertEquals(List.of(id("bob")), raised.stage().handRaiseQueue());
        assertEquals(List.of(id("host"), id("alice")), seated.stage().speakers());
        assertEquals(List.of(id("bob")), seated.stage().handRaiseQueue());
    }

    @Test
    void joiningAnExistingRoomRestoresMissingEngagementMetadata() {
        String roomId = createRoom("host", "Existing room", 3);
        join(roomId, "host");
        redis.sync().del(RedisRepository.roomKey(uuid(roomId), "engagement"));

        join(roomId, "host");

        assertEquals(HttpStatus.OK, postJson(roomId, "/activity", "host",
                Map.of("type", "HOT_SEAT", "prompt", "Coffee or tea?")).status());
    }

    @Test
    void onlyHostCanStartHotSeatAndItsDurationStaysBounded() {
        String roomId = createRoom("host", "Duration validation", 3);
        var presence = "voiceroom:{" + roomId + "}:presence";
        redis.sync().zadd(presence, (double) Long.MAX_VALUE, id("host").toString());
        redis.sync().zadd(presence, (double) Long.MAX_VALUE, id("moderator").toString());
        postEmpty(roomId, "/moderators/" + id("moderator"), "host");

        for (int duration : List.of(60, 90, 120, 240, 300)) {
            assertEquals(HttpStatus.OK, postJson(roomId, "/activity", "host",
                    Map.of("type", "HOT_SEAT", "prompt", "Coffee or tea?", "durationSeconds", duration)).status());
        }

        var outsideRange = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity", "host",
                Map.of("type", "HOT_SEAT", "prompt", "Coffee or tea?", "durationSeconds", 59)));
        assertEquals(HttpStatus.BAD_REQUEST, outsideRange.getStatus());

        var unsupportedDuration = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity", "host",
                Map.of("type", "HOT_SEAT", "prompt", "Coffee or tea?", "durationSeconds", 301)));
        assertEquals(HttpStatus.BAD_REQUEST, unsupportedDuration.getStatus());

        var unsupportedActivity = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity", "host",
                Map.of("type", "TWO_TRUTHS", "durationSeconds", 60)));
        assertEquals(HttpStatus.BAD_REQUEST, unsupportedActivity.getStatus());

        var moderatorDuration = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity", "moderator",
                Map.of("type", "HOT_SEAT", "prompt", "Coffee or tea?", "durationSeconds", 240)));
        assertEquals(HttpStatus.FORBIDDEN, moderatorDuration.getStatus());

        assertProblem(HttpStatus.FORBIDDEN, "not-room-host", () -> postJson(roomId, "/activity", "moderator",
                Map.of("type", "HOT_SEAT", "prompt", "Coffee or tea?")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void hotSeatLocksStageMicsToTheHostAndCurrentSpeakerAndAllowsEarlyHandoff() {
        String roomId = createRoom("host", "Hot Seat mic lock", 4);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");
        seatSpeaker(roomId, "bob");

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "HOT_SEAT",
                "prompt", "Coffee or tea?",
                "speakerUserId", id("alice").toString()));
        Map<String, Object> startedUpdate = (Map<String, Object>) started.body();
        Map<String, Object> activity = (Map<String, Object>) startedUpdate.get("activity");
        String activityId = (String) activity.get("id");

        assertEquals(true, join(roomId, "host").get("canPublishAudio"));
        assertEquals(true, join(roomId, "alice").get("canPublishAudio"));
        assertEquals(false, join(roomId, "bob").get("canPublishAudio"));
        assertTrue(gateway.permissionChanges.contains(new PermissionChange(
                uuid(roomId), id("bob"), false)));
        assertTrue(gateway.mutes.contains(new Removal(uuid(roomId), id("bob"))));
        assertProblem(HttpStatus.FORBIDDEN, "mic-turn-locked",
                () -> postJson(roomId, "/stage/self-mute", "bob", Map.of("muted", false)));
        assertProblem(HttpStatus.FORBIDDEN, "mic-turn-locked",
                () -> postJson(roomId, "/activity/next-turn", "bob", Map.of("id", activityId)));

        var advanced = postJson(roomId, "/activity/next-turn", "alice", Map.of("id", activityId));
        Map<String, Object> advancedUpdate = (Map<String, Object>) advanced.body();
        Map<String, Object> nextActivity = (Map<String, Object>) advancedUpdate.get("activity");
        String nextSpeakerId = (String) nextActivity.get("speakerUserId");
        assertNotEquals(id("alice").toString(), nextSpeakerId);
        assertEquals(false, join(roomId, "alice").get("canPublishAudio"));
        assertEquals(true, join(roomId, "host").get("canPublishAudio"));
        boolean bobHasTurn = nextSpeakerId.equals(id("bob").toString());
        assertEquals(bobHasTurn, join(roomId, "bob").get("canPublishAudio"));

        assertEquals(HttpStatus.NO_CONTENT, delete(roomId, "/activity", "host").status());
        assertEquals(true, join(roomId, "alice").get("canPublishAudio"));
        assertEquals(true, join(roomId, "bob").get("canPublishAudio"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void repeatedAdvanceIsRejectedForTheObservedSpeakingTurn() {
        for (String mode : List.of("HOT_SEAT", "FINISH_SENTENCE")) {
            String host = "host-" + mode;
            String roomId = createRoom(host, "Speaking turn " + mode, 4);
            join(roomId, host);
            redis.sync().zadd(RedisRepository.roomKey(uuid(roomId), "presence"),
                    System.currentTimeMillis(), id(host).toString());

            var started = postEngagement(roomId, "/activity", host, Map.of(
                    "type", mode,
                    mode.equals("HOT_SEAT") ? "prompt" : "stem", "What happened next?",
                    "speakerUserId", id(host).toString()));
            var startedActivity = (Map<String, Object>) started.get("activity");
            String activityId = (String) startedActivity.get("id");
            int observedTurn = ((Number) startedActivity.get("turn")).intValue();
            var command = Map.of("id", activityId,
                    "expectedTurn", observedTurn, "speakerUserId", id(host).toString());

            var advanced = postEngagement(roomId, "/activity/next-turn", host, command);
            var active = (Map<String, Object>) advanced.get("activity");
            assertEquals(observedTurn + 1, ((Number) active.get("turn")).intValue());
            assertProblem(HttpStatus.CONFLICT, "activity-not-found",
                    () -> postJson(roomId, "/activity/next-turn", host, command));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void timedPollClosesAlongsideQuizWithoutAnotherClientRequest() {
        String roomId = createRoom("host", "Timed activities", 4);
        join(roomId, "host");
        join(roomId, "listener");
        // The fake media gateway doesn't send LiveKit participant presence events.
        String presence = RedisRepository.roomKey(uuid(roomId), "presence");
        redis.sync().zadd(presence, System.currentTimeMillis(), id("host").toString());
        redis.sync().zadd(presence, System.currentTimeMillis(), id("listener").toString());
        postJson(roomId, "/activity", "host", Map.of(
                "type", "QUIZ_ROUND", "prompt", "Choose one.", "options", List.of("One", "Two"),
                "answerIndex", 0, "explanation", "Read the explanation together.", "durationSeconds", 15));
        var poll = postEngagement(roomId, "/activity/poll", "host", Map.of(
                "question", "Which topic next?", "optionA", "Food", "optionB", "Travel",
                "anonymous", true, "hideResultsUntilClose", true, "durationSeconds", 15));
        var open = (Map<String, Object>) poll.get("poll");
        var vote = postEngagement(roomId, "/activity/poll/vote", "listener",
                Map.of("id", open.get("id"), "choice", "B"));
        var hidden = (Map<String, Object>) vote.get("poll");
        assertEquals(true, hidden.get("resultsHidden"));
        assertEquals(0, ((Number) hidden.get("countB")).intValue());
        assertFalse(hidden.containsKey("votersB"));

        var room = uuid(roomId);
        await("both activity deadline broadcasts", 24_000, () ->
                gateway.events.stream().anyMatch(e -> e.roomId().equals(room) && e.type() == RoomEventType.POLL_CLOSED)
                && gateway.events.stream().anyMatch(e -> e.roomId().equals(room) && e.type() == RoomEventType.ACTIVITY_REVEALED));
        var closed = gateway.events.stream().filter(e -> e.roomId().equals(room)
                && e.type() == RoomEventType.POLL_CLOSED).findFirst().orElseThrow().engagement().poll();
        assertEquals("CLOSED", closed.status());
        assertEquals(1, closed.countB());
        assertTrue(closed.votersB() == null || closed.votersB().isEmpty());
        var reveal = gateway.events.stream().filter(e -> e.roomId().equals(room)
                && e.type() == RoomEventType.ACTIVITY_REVEALED).findFirst().orElseThrow().engagement();
        assertEquals(10_000L, reveal.activity().quizReviewEndsAt() - reveal.serverNow());
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlyHostCanLaunchTwoTruthsAndPollWhileOthersCanPlay() {
        String roomId = createRoom("host", "Host-only game launch", 8);
        var presence = "voiceroom:{" + roomId + "}:presence";
        for (String user : List.of("host", "moderator", "speaker", "listener")) {
            redis.sync().zadd(presence, (double) Long.MAX_VALUE, id(user).toString());
        }
        redis.sync().zadd("voiceroom:{" + roomId + "}:stage", 1, id("speaker").toString());
        postEmpty(roomId, "/moderators/" + id("moderator"), "host");

        var truths = Map.of("type", "TWO_TRUTHS",
                "statements", List.of("I have a cat", "I play tennis", "I live on Mars"), "oddIndex", 2);
        var poll = Map.of("question", "What next?", "optionA", "Food", "optionB", "Travel");
        for (String nonHost : List.of("moderator", "speaker", "listener")) {
            assertProblem(HttpStatus.FORBIDDEN, "not-room-host", () -> postJson(roomId, "/activity", nonHost, truths));
            assertProblem(HttpStatus.FORBIDDEN, "not-room-host", () -> postJson(roomId, "/activity/poll", nonHost, poll));
        }

        var started = (Map<String, Object>) postEngagement(roomId, "/activity", "host", truths).get("activity");
        var opened = (Map<String, Object>) postEngagement(roomId, "/activity/poll", "host", poll).get("poll");
        assertEquals(HttpStatus.OK, postJson(roomId, "/activity/guess", "speaker",
                Map.of("id", started.get("id"), "choice", 2)).status());
        assertEquals(HttpStatus.OK, postJson(roomId, "/activity/poll/vote", "listener",
                Map.of("id", opened.get("id"), "choice", "B")).status());
        assertEquals(HttpStatus.OK, http.exchange(HttpRequest.DELETE(path(roomId, "/activity/poll"),
                Map.of("id", opened.get("id"))).bearerAuth(token("moderator"))).status());
    }

    private Map<String, Object> postEngagement(String roomId, String suffix, String user, Object body) {
        return http.retrieve(HttpRequest.POST(path(roomId, suffix), body).bearerAuth(token(user)), MAP);
    }

    @Test
    @SuppressWarnings("unchecked")
    void hotSeatPointsRequireTheCurrentSpeakerToFinishTheirOwnTurn() {
        String roomId = createRoom("host", "Fair Hot Seat", 4);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");
        seatSpeaker(roomId, "bob");

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "HOT_SEAT",
                "prompt", "What is a tiny thing you take seriously?",
                "speakerUserId", id("alice").toString()));
        Map<String, Object> startedUpdate = (Map<String, Object>) started.body();
        Map<String, Object> activity = (Map<String, Object>) startedUpdate.get("activity");
        String activityId = (String) activity.get("id");

        var skipped = postJson(roomId, "/activity/next-turn", "host", Map.of(
                "id", activityId,
                "speakerUserId", id("bob").toString()));
        Map<String, Object> skippedUpdate = (Map<String, Object>) skipped.body();
        Map<String, Object> skippedGamification = (Map<String, Object>) skippedUpdate.get("gamification");
        List<Map<String, Object>> skippedPlayers = (List<Map<String, Object>>) skippedGamification.get("players");
        Map<String, Object> aliceAfterSkip = skippedPlayers.stream()
                .filter(player -> id("alice").toString().equals(player.get("userId")))
                .findFirst().orElseThrow();
        assertEquals(0, aliceAfterSkip.get("points"));
        assertEquals(0, aliceAfterSkip.get("hotSeatTurnsCount"));

        var completed = postJson(roomId, "/activity/next-turn", "bob", Map.of("id", activityId));
        Map<String, Object> completedUpdate = (Map<String, Object>) completed.body();
        Map<String, Object> completedGamification = (Map<String, Object>) completedUpdate.get("gamification");
        List<Map<String, Object>> completedPlayers = (List<Map<String, Object>>) completedGamification.get("players");
        Map<String, Object> bobAfterFinish = completedPlayers.stream()
                .filter(player -> id("bob").toString().equals(player.get("userId")))
                .findFirst().orElseThrow();
        assertEquals(20, bobAfterFinish.get("points"));
        assertEquals(1, bobAfterFinish.get("hotSeatTurnsCount"));

        String timedRoomId = createRoom("host", "Timed Hot Seat", 3);
        join(timedRoomId, "host");
        seatSpeaker(timedRoomId, "alice");
        var timedStart = postJson(timedRoomId, "/activity", "host", Map.of(
                "type", "HOT_SEAT",
                "prompt", "What is worth doing slowly?",
                "speakerUserId", id("alice").toString(),
                "durationSeconds", 60));
        Map<String, Object> timedStartUpdate = (Map<String, Object>) timedStart.body();
        Map<String, Object> timedActivity = (Map<String, Object>) timedStartUpdate.get("activity");
        String activityKey = RedisRepository.roomKey(uuid(timedRoomId), "activity");
        String storedActivity = redis.sync().get(activityKey);
        String expiredActivity = storedActivity.replaceFirst("\"endsAt\":\\d+", "\"endsAt\":0");
        assertNotEquals(storedActivity, expiredActivity);
        redis.sync().set(activityKey, expiredActivity);

        var autoAdvanced = postJson(timedRoomId, "/activity/next-turn", "host", Map.of(
                "id", timedActivity.get("id"),
                "speakerUserId", id("host").toString()));
        Map<String, Object> autoAdvanceUpdate = (Map<String, Object>) autoAdvanced.body();
        Map<String, Object> autoAdvanceGamification = (Map<String, Object>) autoAdvanceUpdate.get("gamification");
        List<Map<String, Object>> autoAdvancePlayers = (List<Map<String, Object>>) autoAdvanceGamification.get("players");
        Map<String, Object> aliceAfterTimedTurn = autoAdvancePlayers.stream()
                .filter(player -> id("alice").toString().equals(player.get("userId")))
                .findFirst().orElseThrow();
        assertEquals(20, aliceAfterTimedTurn.get("points"));
        assertEquals(1, aliceAfterTimedTurn.get("hotSeatTurnsCount"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void storyLinesGiveEqualParticipationPointsRegardlessOfLengthOrTwistWords() {
        String roomId = createRoom("host", "Fair Story Chain", 4);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");
        seatSpeaker(roomId, "bob");

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "FINISH_SENTENCE",
                "stem", "The train stopped in the middle of nowhere because…",
                "speakerUserId", id("alice").toString()));
        Map<String, Object> startedUpdate = (Map<String, Object>) started.body();
        Map<String, Object> activity = (Map<String, Object>) startedUpdate.get("activity");
        String activityId = (String) activity.get("id");

        var firstLine = postJson(roomId, "/activity/story-line", "alice", Map.of("text", "Fair enough."));
        Map<String, Object> firstUpdate = (Map<String, Object>) firstLine.body();
        Map<String, Object> firstGamification = (Map<String, Object>) firstUpdate.get("gamification");
        List<Map<String, Object>> firstPlayers = (List<Map<String, Object>>) firstGamification.get("players");
        Map<String, Object> aliceStats = firstPlayers.stream()
                .filter(player -> id("alice").toString().equals(player.get("userId")))
                .findFirst().orElseThrow();
        assertEquals(20, aliceStats.get("storyPoints"));

        postJson(roomId, "/activity/next-turn", "host", Map.of(
                "id", activityId,
                "speakerUserId", id("bob").toString()));
        var secondLine = postJson(roomId, "/activity/story-line", "bob", Map.of(
                "text", "Suddenly, the quietest passenger stood up, offered everyone a map, and explained that the next station was actually a tiny library hidden below the river."));
        Map<String, Object> secondUpdate = (Map<String, Object>) secondLine.body();
        Map<String, Object> secondGamification = (Map<String, Object>) secondUpdate.get("gamification");
        List<Map<String, Object>> secondPlayers = (List<Map<String, Object>>) secondGamification.get("players");
        Map<String, Object> bobStats = secondPlayers.stream()
                .filter(player -> id("bob").toString().equals(player.get("userId")))
                .findFirst().orElseThrow();
        assertEquals(20, bobStats.get("storyPoints"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void quizAnswersStayPrivateForServerRevealAndWordAnswersCanBeRevealedByHost() {
        String roomId = createRoom("host", "Quick quiz", 3);
        join(roomId, "host");
        join(roomId, "guest");

        var forbiddenStart = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity", "guest",
                Map.of("type", "QUIZ_ROUND", "prompt", "Pick one", "options", List.of("A", "B"), "answerIndex", 1)));
        assertEquals(HttpStatus.FORBIDDEN, forbiddenStart.getStatus());
        var forbiddenWordChallenge = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity", "guest",
                Map.of("type", "WORD_CHALLENGE", "prompt", "A clue", "answerText", "secret")));
        assertEquals(HttpStatus.FORBIDDEN, forbiddenWordChallenge.getStatus());

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "QUIZ_ROUND", "prompt", "Pick one", "options", List.of("A", "B", "C", "D"),
                "answerIndex", 3));
        Map<String, Object> startedUpdate = (Map<String, Object>) started.body();
        Map<String, Object> startedActivity = (Map<String, Object>) startedUpdate.get("activity");
        String activityId = (String) startedActivity.get("id");
        assertFalse(startedActivity.containsKey("answerIndex"));
        assertFalse(startedActivity.containsKey("source"));

        Map<String, Object> guestSession = join(roomId, "guest");
        Map<String, Object> snapshot = (Map<String, Object>) guestSession.get("snapshot");
        Map<String, Object> guestActivity = (Map<String, Object>) snapshot.get("activity");
        assertFalse(guestActivity.containsKey("answerIndex"));
        assertFalse(guestActivity.containsKey("source"));

        assertEquals(HttpStatus.NO_CONTENT, postJson(roomId, "/activity/guess", "guest",
                Map.of("id", activityId, "choice", 3)).status());
        var invalidChoice = assertThrows(HttpClientResponseException.class, () -> postJson(roomId, "/activity/guess", "guest",
                Map.of("id", activityId, "choice", 4)));
        assertEquals(HttpStatus.BAD_REQUEST, invalidChoice.getStatus());

        var manualQuizReveal = assertThrows(HttpClientResponseException.class, () -> postJson(roomId,
                "/activity/reveal", "host", Map.of("id", activityId)));
        assertEquals(HttpStatus.FORBIDDEN, manualQuizReveal.getStatus());

        var wordStarted = postJson(roomId, "/activity", "host", Map.of(
                "type", "WORD_CHALLENGE", "prompt", "A vehicle that runs on rails.", "answerText", "train"));
        Map<String, Object> wordUpdate = (Map<String, Object>) wordStarted.body();
        Map<String, Object> wordActivity = (Map<String, Object>) wordUpdate.get("activity");
        String wordActivityId = (String) wordActivity.get("id");
        assertFalse(wordActivity.containsKey("answerText"));
        assertFalse(wordActivity.containsKey("source"));

        Map<String, Object> updatedGuestSession = join(roomId, "guest");
        Map<String, Object> updatedSnapshot = (Map<String, Object>) updatedGuestSession.get("snapshot");
        Map<String, Object> hiddenWordActivity = (Map<String, Object>) updatedSnapshot.get("activity");
        assertFalse(hiddenWordActivity.containsKey("answerText"));
        assertFalse(hiddenWordActivity.containsKey("source"));

        var wordReveal = postJson(roomId, "/activity/reveal", "host", Map.of("id", wordActivityId));
        Map<String, Object> wordRevealUpdate = (Map<String, Object>) wordReveal.body();
        Map<String, Object> revealedWordActivity = (Map<String, Object>) wordRevealUpdate.get("activity");
        assertEquals("train", revealedWordActivity.get("answerText"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void wordClueRanksMultipleSolversAndKeepsTheAnswerHiddenUntilReveal() throws InterruptedException {
        String roomId = createRoom("host", "Word clue race", 4);
        join(roomId, "host");
        join(roomId, "alice");
        join(roomId, "bob");
        join(roomId, "chadia");

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "WORD_CHALLENGE",
                "prompt", "A vehicle that runs on rails.",
                "answerText", "train"));
        Map<String, Object> startedUpdate = (Map<String, Object>) started.body();
        Map<String, Object> startedActivity = (Map<String, Object>) startedUpdate.get("activity");
        String activityId = (String) startedActivity.get("id");

        var firstSolve = postJson(roomId, "/activity/word-guess", "alice", Map.of("guess", "train"));
        Map<String, Object> firstUpdate = (Map<String, Object>) firstSolve.body();
        Map<String, Object> firstActivity = (Map<String, Object>) firstUpdate.get("activity");
        assertFalse(firstActivity.containsKey("answerText"));
        assertEquals(100, wordPlayer(firstUpdate, "alice").get("wordPoints"));

        var secondSolve = postJson(roomId, "/activity/word-guess", "bob", Map.of("guess", "train"));
        Map<String, Object> secondUpdate = (Map<String, Object>) secondSolve.body();
        assertFalse(((Map<String, Object>) secondUpdate.get("activity")).containsKey("answerText"));
        assertEquals(75, wordPlayer(secondUpdate, "bob").get("wordPoints"));

        var thirdSolve = postJson(roomId, "/activity/word-guess", "chadia", Map.of("guess", "train"));
        Map<String, Object> thirdUpdate = (Map<String, Object>) thirdSolve.body();
        assertEquals(55, wordPlayer(thirdUpdate, "chadia").get("wordPoints"));

        Thread.sleep(1_600);
        var duplicateSolve = postJson(roomId, "/activity/word-guess", "alice", Map.of("guess", "train"));
        Map<String, Object> duplicateUpdate = (Map<String, Object>) duplicateSolve.body();
        assertEquals(100, wordPlayer(duplicateUpdate, "alice").get("wordPoints"));

        var revealed = postJson(roomId, "/activity/reveal", "host", Map.of("id", activityId));
        Map<String, Object> revealUpdate = (Map<String, Object>) revealed.body();
        assertEquals("train", ((Map<String, Object>) revealUpdate.get("activity")).get("answerText"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> wordPlayer(Object update, String user) {
        Map<String, Object> response = (Map<String, Object>) update;
        Map<String, Object> gamification = (Map<String, Object>) response.get("gamification");
        List<Map<String, Object>> players = (List<Map<String, Object>>) gamification.get("players");
        return players.stream()
                .filter(player -> id(user).toString().equals(player.get("userId")))
                .findFirst().orElseThrow();
    }

    @Test
    @SuppressWarnings("unchecked")
    void quizChainsAreStoredInRedisSharedWithTheRoomAndAdvancedByModerators() {
        String roomId = createRoom("host", "Quiz chain", 3);
        join(roomId, "host");
        join(roomId, "guest");
        Map<String, Object> chain = Map.of(
                "categoryLabel", "Science & Nature",
                "items", List.of(Map.of(
                        "prompt", "Which planet is closest to the Sun?",
                        "options", List.of("Venus", "Mercury", "Earth"),
                        "answerIndex", 1)));

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "QUIZ_ROUND",
                "prompt", "What force keeps planets in orbit?",
                "options", List.of("Gravity", "Friction", "Magnetism"),
                "answerIndex", 0,
                "quizChain", chain));
        Map<String, Object> startedUpdate = (Map<String, Object>) started.body();
        Map<String, Object> startedActivity = (Map<String, Object>) startedUpdate.get("activity");
        String firstActivityId = (String) startedActivity.get("id");
        Map<String, Object> firstProgress = (Map<String, Object>) startedActivity.get("quizChain");
        assertEquals(1, firstProgress.get("currentNumber"));
        assertEquals(2, firstProgress.get("totalCount"));
        assertEquals(1, firstProgress.get("remainingCount"));
        assertEquals("Science & Nature", firstProgress.get("categoryLabel"));
        assertEquals(15_000L, ((Number) startedActivity.get("endsAt")).longValue()
                - ((Number) startedActivity.get("startedAt")).longValue());
        assertFalse(firstProgress.containsKey("items"));
        assertFalse(startedActivity.containsKey("answerIndex"));

        Map<String, Object> guestSession = join(roomId, "guest");
        Map<String, Object> guestSnapshot = (Map<String, Object>) guestSession.get("snapshot");
        Map<String, Object> guestActivity = (Map<String, Object>) guestSnapshot.get("activity");
        Map<String, Object> guestProgress = (Map<String, Object>) guestActivity.get("quizChain");
        assertEquals(1, guestProgress.get("remainingCount"));
        assertFalse(guestProgress.containsKey("items"));

        var clientAdvance = assertThrows(HttpClientResponseException.class, () -> postJson(roomId,
                "/activity/quiz-chain/next", "host", Map.of("id", firstActivityId)));
        assertEquals(HttpStatus.NOT_FOUND, clientAdvance.getStatus());
        var clientStop = assertThrows(HttpClientResponseException.class, () -> postJson(roomId,
                "/activity/quiz-chain/stop", "host", Map.of("id", firstActivityId)));
        assertEquals(HttpStatus.NOT_FOUND, clientStop.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void quizChainsAcceptFifteenRounds() {
        String roomId = createRoom("host", "Long quiz", 3);
        join(roomId, "host");
        var items = IntStream.range(0, 14)
                .mapToObj(index -> Map.of(
                        "prompt", "Question " + index,
                        "options", List.of("Choice A", "Choice B"),
                        "answerIndex", 0))
                .toList();

        var started = postJson(roomId, "/activity", "host", Map.of(
                "type", "QUIZ_ROUND",
                "prompt", "First question",
                "options", List.of("Choice A", "Choice B"),
                "answerIndex", 0,
                "quizChain", Map.of("categoryLabel", "General", "items", items)));

        Map<String, Object> update = (Map<String, Object>) started.body();
        Map<String, Object> activity = (Map<String, Object>) update.get("activity");
        Map<String, Object> progress = (Map<String, Object>) activity.get("quizChain");
        assertEquals(15, progress.get("totalCount"));
        assertEquals(14, progress.get("remainingCount"));
    }

    @Test
    void peopleArrivingAndLeavingAreAnnouncedInBatchesNotOneByOne() {
        String roomId = createRoom("host", "Crowd", 3);
        for (int i = 0; i < 6; i++) {
            join(roomId, "guest-" + i);
        }
        await("the arrivals to be announced", 5000, () -> arrivals(roomId).size() == 6);

        postEmpty(roomId, "/participants/leave", "guest-0");
        await("the departure to be announced", 5000, () -> gateway.presenceEvents.stream().anyMatch(e -> e.presence().left().contains(id("guest-0"))));

        var thisRoom = gateway.presenceEvents.stream().filter(e -> e.roomId().equals(uuid(roomId))).toList();
        assertTrue(thisRoom.size() < 6, "six arrivals must not mean six events: " + thisRoom);
        var last = thisRoom.getLast().presence();
        assertEquals(5, last.participantCount());
        assertEquals(List.of(), gateway.events, "people coming and going never touch the stage events");
    }

    private java.util.Set<java.util.UUID> arrivals(String roomId) {
        return gateway.presenceEvents.stream().filter(e -> e.roomId().equals(uuid(roomId)))
                .flatMap(e -> e.presence().joined().stream()).collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void repeatedTapsOnTheHandButtonBroadcastOnlyTheRealChange() {
        String roomId = createRoom("host", "Tap tap", 3);
        join(roomId, "bob");

        for (int i = 0; i < 5; i++) {
            assertEquals(HttpStatus.ACCEPTED, postEmpty(roomId, "/stage/raise-hand", "bob").status());
        }
        delete(roomId, "/stage/raise-hand", "bob");
        delete(roomId, "/stage/raise-hand", "bob");
        postEmpty(roomId, "/stage/raise-hand", "bob");

        assertEquals(List.of("HAND_RAISED:" + id("bob"), "HAND_LOWERED:" + id("bob"), "HAND_RAISED:" + id("bob")),
                gateway.events.stream().map(e -> e.type() + ":" + e.targetUserId()).toList());
    }

    @Test
    void aListenerLeavingChangesNothingOnTheStageSoNothingIsBroadcast() {
        String roomId = createRoom("host", "Quiet leave", 3);
        join(roomId, "host");
        join(roomId, "bob");

        postEmpty(roomId, "/participants/leave", "bob");

        assertEquals(List.of(), gateway.events);
    }

    // ---- stage ------------------------------------------------------------------------------------

    @Test
    void stageScriptsKeepWorkingAfterRedisForgetsThem() {
        String roomId = createRoom("host", "Script flush", 2);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");                   // runs the scripts by SHA
        redis.sync().scriptFlush();                     // what a Redis restart or failover does
        join(roomId, "bob");
        postEmpty(roomId, "/stage/raise-hand", "bob");  // NOSCRIPT -> falls back to sending the source
        assertEquals(ids("bob"), getStage(roomId).get("handRaiseQueue"));
        postEmpty(roomId, "/stage/leave", "alice");     // freed seat stays open; no queue auto-promotion
        assertEquals(new HashSet<>(ids("host")), speakers(roomId));
        assertEquals(ids("bob"), getStage(roomId).get("handRaiseQueue"));
    }

    @Test
    void concurrentSeatClaimsNeverOverfillTheStage() throws Exception {
        String roomId = createRoom("host", "Race", 2);   // the host plus exactly one free seat
        List<String> racers = java.util.stream.IntStream.range(0, 5).mapToObj(i -> "racer" + i).toList();
        racers.forEach(racer -> {
            join(roomId, racer);
            postEmpty(roomId, "/stage/moderator/" + id(racer), "host");
        });

        var startTogether = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(racers.size())) {
            List<java.util.concurrent.Future<Boolean>> claims = racers.stream().map(racer -> pool.submit(() -> {
                startTogether.await();
                try {
                    post(roomId, "/stage/join", racer);
                    return true;
                } catch (HttpClientResponseException e) {
                    assertEquals(HttpStatus.CONFLICT, e.getStatus());
                    return false;
                }
            })).toList();
            startTogether.countDown();
            long winners = 0;
            for (var claim : claims) {
                winners += claim.get() ? 1 : 0;
            }
            assertEquals(1, winners, "exactly one claimant gets the single free seat");
        }
        assertEquals(2, speakers(roomId).size(), "the stage holds the host and the winner, never more than its seats");
    }

    @Test
    void hostPromotesAndDemotes() {
        String roomId = createRoom("host", "Moderated stage", 3);
        join(roomId, "host");
        join(roomId, "bob");
        postEmpty(roomId, "/stage/raise-hand", "bob");

        assertProblem(HttpStatus.FORBIDDEN, "not-room-moderator", () -> postEmpty(roomId, "/stage/promote/" + id("bob"), "alice"));
        assertEquals(HttpStatus.NO_CONTENT, postEmpty(roomId, "/stage/promote/" + id("bob"), "host").status());
        assertEquals(new HashSet<>(ids("host", "bob")), speakers(roomId));
        assertEquals(List.of(), getStage(roomId).get("handRaiseQueue"), "promoted users leave the queue");
        assertTrue(gateway.permissionChanges.contains(new PermissionChange(uuid(roomId), id("bob"), true)));

        assertEquals(HttpStatus.NO_CONTENT, postEmpty(roomId, "/stage/demote/" + id("bob"), "host").status());
        assertEquals(new HashSet<>(ids("host")), speakers(roomId));
        assertTrue(gateway.permissionChanges.contains(new PermissionChange(uuid(roomId), id("bob"), false)));
        assertProblem(HttpStatus.FORBIDDEN, "host-cannot-leave-stage", () -> postEmpty(roomId, "/stage/demote/" + id("host"), "host"));
    }

    @Test
    void cachedRoomSnapshotsAreNotUsedToAuthorizeStageActions() {
        String roomId = createRoom("host", "Fresh authority", 3);
        join(roomId, "host");
        join(roomId, "alice");
        join(roomId, "guest");
        getRoom(roomId);

        var storedRoom = rooms.findById(uuid(roomId)).orElseThrow();
        rooms.update(storedRoom.withHost(id("alice")));

        assertProblem(HttpStatus.FORBIDDEN, "not-room-moderator",
                () -> postEmpty(roomId, "/stage/invite/" + id("guest"), "host"));
    }

    @Test
    void unauthorizedMicInviteDoesNotQueryLiveKitForTargetPresence() {
        String roomId = createRoom("host", "Private invite", 3);
        join(roomId, "host");
        join(roomId, "member");
        join(roomId, "guest");
        gateway.connectedParticipants.add(new Removal(uuid(roomId), id("guest")));
        gateway.participantConnectionChecks.set(0);

        assertProblem(HttpStatus.FORBIDDEN, "not-room-moderator", () -> postJson(roomId,
                "/stage/invite/" + id("guest"), "member", Map.of("note", "Want to join the conversation?")));

        assertEquals(0, gateway.participantConnectionChecks.get());
    }

    @Test
    void hostMutesASpeakerAndNobodyElseCan() {
        String roomId = createRoom("host", "Quiet please", 3);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");

        assertProblem(HttpStatus.FORBIDDEN, "not-room-moderator", () -> postEmpty(roomId, "/stage/mute/" + id("alice"), "alice"));
        assertTrue(gateway.mutes.isEmpty(), "a refused request must not reach the media server");

        assertEquals(HttpStatus.NO_CONTENT, postEmpty(roomId, "/stage/mute/" + id("alice"), "host").status());
        assertEquals(List.of(new Removal(uuid(roomId), id("alice"))), gateway.mutes);
    }

    @Test
    void aFullStagePromotionIsRefusedAndAHandCanBeLowered() {
        String roomId = createRoom("host", "Full", 2);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");
        join(roomId, "bob");
        postEmpty(roomId, "/stage/raise-hand", "bob");

        assertProblem(HttpStatus.CONFLICT, "stage-full", () -> postEmpty(roomId, "/stage/promote/" + id("bob"), "host"));
        assertEquals(HttpStatus.NO_CONTENT, delete(roomId, "/stage/raise-hand", "bob").status());
        assertEquals(List.of(), getStage(roomId).get("handRaiseQueue"));
    }

    // ---- moderation -------------------------------------------------------------------------------

    @Test
    void hostKicksAListenerWhoCannotComeBack() {
        String roomId = createRoom("host", "Moderation", 3);
        join(roomId, "host");
        join(roomId, "mallory");
        postEmpty(roomId, "/stage/raise-hand", "mallory");

        assertProblem(HttpStatus.FORBIDDEN, "not-room-moderator", () -> delete(roomId, "/participants/" + id("host"), "mallory"));
        assertProblem(HttpStatus.UNPROCESSABLE_ENTITY, "cannot-kick-host", () -> delete(roomId, "/participants/" + id("host"), "host"));
        assertEquals(HttpStatus.NO_CONTENT, delete(roomId, "/participants/" + id("mallory"), "host").status());

        assertEquals(ids("host"), getParticipants(roomId).stream().map(p -> p.get("userId")).toList());
        assertEquals(List.of(), getStage(roomId).get("handRaiseQueue"));
        assertEquals(List.of(new Removal(uuid(roomId), id("mallory"))), gateway.removals);
        assertProblem(HttpStatus.FORBIDDEN, "kicked-from-room", () -> join(roomId, "mallory"));
        webhook("participant_joined", roomId, "mallory");
        assertEquals(ids("host"), getParticipants(roomId).stream().map(p -> p.get("userId")).toList(),
                "a kicked client whose media connects again must not reappear in the room");
    }

    @Test
    void kickingASpeakerFreesTheirSeatForTheNextHandRaiser() {
        String roomId = createRoom("host", "Kick speaker", 2);
        join(roomId, "host");
        seatSpeaker(roomId, "alice");
        join(roomId, "bob");
        postEmpty(roomId, "/stage/raise-hand", "bob");

        delete(roomId, "/participants/" + id("alice"), "host");

        assertEquals(new HashSet<>(ids("host")), speakers(roomId));
        assertEquals(ids("bob"), getStage(roomId).get("handRaiseQueue"));
        assertEquals(HttpStatus.NO_CONTENT, postEmpty(roomId, "/stage/promote/" + id("bob"), "host").status());
        assertEquals(new HashSet<>(ids("host", "bob")), speakers(roomId));
        assertTrue(gateway.permissionChanges.contains(new PermissionChange(uuid(roomId), id("bob"), true)));
    }

    // ---- low-bandwidth mode -----------------------------------------------------------------------

    @Test
    void lowBandwidthModePrunesSecondaryTracksAndOptimalRestoresThem() {
        String roomId = createRoom("host", "Network mode", 3);
        join(roomId, "bob");

        assertEquals(HttpStatus.NO_CONTENT, postJson(roomId, "/stage/network-mode", "bob", Map.of(
                "mode", "LOW_BANDWIDTH", "secondaryTrackSidsToDrop", List.of("TR_a", "TR_b"), "primaryTrackSidsToKeep", List.of("TR_main"))).status());
        assertEquals(List.of(
                new SubscriptionChange(uuid(roomId), id("bob"), List.of("TR_a", "TR_b"), false),
                new SubscriptionChange(uuid(roomId), id("bob"), List.of("TR_main"), true)), gateway.subscriptionChanges);

        gateway.subscriptionChanges.clear();
        postJson(roomId, "/stage/network-mode", "bob", Map.of("mode", "OPTIMAL"));
        assertEquals(1, gateway.subscriptionChanges.size());
        SubscriptionChange restore = gateway.subscriptionChanges.getFirst();
        assertTrue(restore.subscribe());
        assertEquals(List.of("TR_a", "TR_b"), restore.trackSids().stream().sorted().toList(), "the server remembered what it pruned");

        gateway.subscriptionChanges.clear();
        postJson(roomId, "/stage/network-mode", "bob", Map.of("mode", "OPTIMAL"));
        assertEquals(List.of(), gateway.subscriptionChanges, "nothing left to restore");
    }

    @Test
    void theTrackListsOfLowBandwidthModeAreBoundedSoNobodyCanFillRedisWithThem() {
        String roomId = createRoom("host", "Bounded", 3);
        join(roomId, "bob");
        List<String> tooMany = java.util.stream.IntStream.range(0, 21).mapToObj(i -> "TR_" + i).toList();

        assertProblem(HttpStatus.BAD_REQUEST, null, () -> postJson(roomId, "/stage/network-mode", "bob",
                Map.of("mode", "LOW_BANDWIDTH", "secondaryTrackSidsToDrop", tooMany)));
        assertProblem(HttpStatus.BAD_REQUEST, null, () -> postJson(roomId, "/stage/network-mode", "bob",
                Map.of("mode", "LOW_BANDWIDTH", "secondaryTrackSidsToDrop", List.of("T".repeat(65)))));
        assertProblem(HttpStatus.BAD_REQUEST, null, () -> postJson(roomId, "/stage/network-mode", "bob",
                Map.of("mode", "LOW_BANDWIDTH", "primaryTrackSidsToKeep", List.of(""))));
        assertEquals(List.of(), gateway.subscriptionChanges, "a refused request changes nothing");
        assertEquals(HttpStatus.NO_CONTENT, postJson(roomId, "/stage/network-mode", "bob",
                Map.of("mode", "LOW_BANDWIDTH", "secondaryTrackSidsToDrop", tooMany.subList(0, 20))).status());
    }

    // ---- access control: only people in the room act in it ---------------------------------------------

    @Test
    void aPersonTheHostRemovedCannotGetBackOnTheStageEitherNorRaiseAHand() {
        String roomId = createRoom("host", "Removed", 4);
        join(roomId, "host");
        join(roomId, "mallory");
        assertEquals(HttpStatus.NO_CONTENT, delete(roomId, "/participants/" + id("mallory"), "host").status());

        assertProblem(HttpStatus.FORBIDDEN, null, () -> post(roomId, "/stage/join", "mallory"));
        assertProblem(HttpStatus.FORBIDDEN, null, () -> postEmpty(roomId, "/stage/raise-hand", "mallory"));
        assertProblem(HttpStatus.FORBIDDEN, "kicked-from-room", () -> join(roomId, "mallory"));
        assertFalse(speakers(roomId).contains(id("mallory").toString()), "no seat, and so no token to speak with");
        assertEquals(List.of(), getStage(roomId).get("handRaiseQueue"));
    }

    @Test
    void someoneWhoNeverJoinedTheRoomCannotTakeASeatRaiseAHandOrChangeNetworkMode() {
        String roomId = createRoom("host", "Members only", 4);
        join(roomId, "host");

        assertProblem(HttpStatus.FORBIDDEN, "not-in-room", () -> post(roomId, "/stage/join", "stranger"));
        assertProblem(HttpStatus.FORBIDDEN, "not-in-room", () -> postEmpty(roomId, "/stage/raise-hand", "stranger"));
        assertProblem(HttpStatus.FORBIDDEN, "not-in-room", () -> postJson(roomId, "/stage/network-mode", "stranger", Map.of("mode", "OPTIMAL")));
        assertEquals(List.of(), getStage(roomId).get("handRaiseQueue"));
        assertEquals(List.of(), gateway.permissionChanges, "no permission was handed out");
    }

    // ---- helpers ----------------------------------------------------------------------------------

    private Set<String> speakers(String roomId) {
        @SuppressWarnings("unchecked")
        List<String> speakers = (List<String>) getStage(roomId).get("speakers");
        return new HashSet<>(speakers);
    }

    private String statusOf(String roomId, String userName) {
        return getParticipants(roomId).stream()
                .filter(p -> id(userName).toString().equals(p.get("userId")))
                .map(p -> (String) p.get("status"))
                .findFirst().orElseThrow();
    }

    private void webhook(String event, String roomId, String userName) {
        assertEquals(HttpStatus.OK, sendWebhook(
                "{\"event\":\"" + event + "\",\"room\":{\"name\":\"" + roomId + "\"},\"participant\":{\"identity\":\"" + id(userName) + "\"}}"));
    }

    /** Sends a webhook signed the way LiveKit signs it: JWT (HS256) carrying the SHA-256 of the body. */
    private HttpStatus sendWebhook(String body) {
        try {
            String hash = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
            String jwt = JWT.create()
                    .withIssuer(API_KEY)
                    .withExpiresAt(new Date(System.currentTimeMillis() + 60_000))
                    .withClaim("sha256", hash)
                    .sign(Algorithm.HMAC256(API_SECRET));
            return http.exchange(HttpRequest.POST("/webhooks/livekit", body)
                    .contentType("application/webhook+json")
                    .header("Authorization", jwt)).status();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
