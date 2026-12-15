package com.sadafm.livecommunication.room.repository;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.dto.response.RoomDirectoryEngagement;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.room.service.WordGuessNormalizer;
import com.sadafm.livecommunication.shared.redis.LuaScript;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.io.ResourceResolver;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Singleton
public class EngagementRepository extends RedisRepository {
    public enum Outcome {
        OK, VOTED, DECLINED, SEATED, FORBIDDEN, TURN_LOCKED, HOST_ONLY, NOT_IN_ROOM, ABSENT, NOT_SEATED, FULL,
        ON_STAGE, TOO_FAST, MIC_INVITE_TOO_FAST, POLL_TOO_FAST, CHOICE_TOO_FAST, GUESS_TOO_FAST,
        ROUND_CHANGED, NO_INVITE, NOT_QUEUED, ROOM_CLOSED, INVALID_CHOICE, NOT_DUE
    }

    public record ActionResult<T>(Outcome outcome, @Nullable T value) {}

    public record InviteResponse(Outcome outcome, @Nullable UUID inviterId, @Nullable Engagement.SeatPass seat) {}

    private final Clock clock;
    private final ObjectMapper json;
    private final LuaScript settings;
    private final LuaScript clear;
    private final LuaScript activity;
    private final LuaScript poll;
    private final LuaScript mic;
    private final LuaScript snapshot;
    private final LuaScript progressAck;
    private final LuaScript directorySummary;

    public EngagementRepository(StatefulRedisConnection<String, String> connection, Clock clock, ObjectMapper json,
                                ResourceResolver resources) {
        super(connection);
        this.clock = clock;
        this.json = json;
        settings = LuaScript.load(resources, "lua/engagement_room_settings.lua");
        clear = LuaScript.load(resources, "lua/clear_room_engagement.lua");
        activity = LuaScript.load(resources, "lua/room_directory_engagement.lua", "lua/engagement_guard.lua", "lua/engagement_activity_actions.lua");
        poll = LuaScript.load(resources, "lua/room_directory_engagement.lua", "lua/engagement_guard.lua", "lua/engagement_poll_actions.lua");
        mic = LuaScript.load(resources, "lua/room_directory_engagement.lua", "lua/stage_seat_functions.lua", "lua/engagement_guard.lua", "lua/room_mic_pass.lua");
        snapshot = LuaScript.load(resources, "lua/engagement_snapshot.lua");
        progressAck = LuaScript.load(resources, "lua/engagement_progress_ack.lua");
        directorySummary = LuaScript.load(resources, "lua/room_directory_engagement.lua", "lua/room_directory_engagement_read.lua");
    }

    public void initialize(UUID roomId, UUID hostId, int seats) {
        settings.execute(connection.sync(), ScriptOutputType.STATUS, new String[]{metaKey(roomId)},
                hostId.toString(), Integer.toString(seats), Long.toString(clock.millis()), "update");
    }

    public void ensureInitialized(UUID roomId, UUID hostId, int seats) {
        settings.execute(connection.sync(), ScriptOutputType.STATUS, new String[]{metaKey(roomId)},
                hostId.toString(), Integer.toString(seats), Long.toString(clock.millis()), "ensure");
    }

    public void updateSettings(UUID roomId, UUID hostId, int seats) {
        initialize(roomId, hostId, seats);
    }

    public void clear(UUID roomId) {
        clear.execute(connection.sync(), ScriptOutputType.INTEGER,
                new String[]{metaKey(roomId), invitesKey(roomId), activityKey(roomId), activityVotesKey(roomId), pollKey(roomId), seatModesKey(roomId), gamificationKey(roomId), progressOutboxKey(roomId), storyLinesKey(roomId)},
                inviteKeyPrefix(roomId), inviteCooldownPrefix(roomId));
    }

    public ActionResult<Engagement.Update> start(UUID roomId, UUID userId, Engagement.Mode type, String prompt, String stem,
                                                 UUID speakerUserId, Integer durationSeconds, List<String> statements,
                                                 Integer oddIndex, String oddExplanation, List<String> options, Integer answerIndex,
                                                 String explanation, String answerText, String flagAssetId,
                                                 EngagementRequests.QuizChain quizChain,
                                                 EngagementRequests.WordChain wordChain, String difficulty,
                                                 String categoryLabel, String packLabel, List<String> followUps,
                                                 String vocabHint) {
        var data = new LinkedHashMap<String,Object>();
        data.put("id", UUID.randomUUID().toString());
        data.put("type", type.name());
        data.put("prompt", type == Engagement.Mode.FINISH_SENTENCE ? stem : prompt);
        data.put("durationSeconds", durationSeconds);
        data.put("speakerUserId", string(speakerUserId));
        data.put("statements", statements);
        data.put("oddIndex", oddIndex);
        data.put("oddExplanation", oddExplanation);
        data.put("options", options);
        data.put("answerIndex", answerIndex);
        data.put("explanation", explanation);
        data.put("answerText", answerText);
        data.put("flagAssetId", flagAssetId);
        data.put("answerNormalized", answerText == null ? null : WordGuessNormalizer.normalize(answerText));
        data.put("wordHintMasks", answerText == null ? null : WordGuessNormalizer.hintMasks(answerText));
        data.put("quizChain", quizChain);
        data.put("wordChain", redisWordChain(wordChain));
        data.put("difficulty", difficulty);
        data.put("categoryLabel", categoryLabel);
        data.put("packLabel", packLabel);
        data.put("followUps", followUps);
        data.put("vocabHint", vocabHint);
        return runJson(activity, roomId, userId, userId, "start", data, Engagement.Update.class);
    }

    private static Map<String, Object> redisWordChain(EngagementRequests.WordChain chain) {
        if (chain == null) return null;
        List<Map<String, Object>> items = chain.items().stream().map(item -> {
            String answer = item.answerText();
            return data("prompt", item.prompt(), "answerText", answer,
                    "answerNormalized", WordGuessNormalizer.normalize(answer),
                    "wordHintMasks", WordGuessNormalizer.hintMasks(answer));
        }).toList();
        return data("categoryLabel", chain.categoryLabel(), "items", items);
    }

    public ActionResult<Engagement.Update> recordStoryLine(UUID roomId, UUID userId, String text, String author,
                                                           UUID activityId, Integer expectedTurn) {
        return runJson(activity, roomId, userId, userId, "story-line", data(
                "lineId", UUID.randomUUID().toString(), "text", text,
                "author", author, "id", string(activityId), "expectedTurn", expectedTurn), Engagement.Update.class);
    }

    /** Host-only in Lua (HOST_ONLY); flips FINISH_SENTENCE status to COMPLETED. */
    public ActionResult<Engagement.Update> completeStory(UUID roomId, UUID userId, UUID activityId) {
        return runJson(activity, roomId, userId, userId, "story-complete",
                data("id", activityId.toString()), Engagement.Update.class);
    }

    /** Sets only the caller's own consent; absent entry means EXCLUDE from shared copies. */
    public ActionResult<Engagement.Update> recordStoryConsent(UUID roomId, UUID userId, UUID activityId,
                                                              Engagement.StoryConsent consent) {
        return runJson(activity, roomId, userId, userId, "story-consent",
                data("id", activityId.toString(), "consent", consent.name()), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> recordWordGuess(UUID roomId, UUID userId, String guess, String author,
                                                           UUID activityId) {
        return runJson(activity, roomId, userId, userId, "word-guess", data(
                "guessId", UUID.randomUUID().toString(), "guessText", guess,
                "normalizedGuess", WordGuessNormalizer.normalize(guess), "author", author, "id", string(activityId)), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> revealWordHint(UUID roomId, UUID userId, UUID activityId) {
        return runJson(activity, roomId, userId, userId, "word-hint",
                data("id", activityId.toString()), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> advanceWordChain(UUID roomId, UUID userId, UUID activityId) {
        return runJson(activity, roomId, userId, userId, "word-next", data(
                "id", activityId.toString(), "nextId", UUID.randomUUID().toString()), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> stopWordChain(UUID roomId, UUID userId, UUID activityId) {
        return runJson(activity, roomId, userId, userId, "word-stop", data(
                "id", activityId.toString()), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> activity(UUID roomId, UUID userId, String action, UUID id, UUID speakerUserId) {
        return activity(roomId, userId, action, id, speakerUserId, null);
    }

    public ActionResult<Engagement.Update> activity(UUID roomId, UUID userId, String action, UUID id,
                                                    UUID speakerUserId, Integer expectedTurn) {
        var data = new LinkedHashMap<String,Object>();
        data.put("id", string(id));
        data.put("speakerUserId", string(speakerUserId));
        if (expectedTurn != null) data.put("expectedTurn", expectedTurn);
        return runJson(activity, roomId, userId, userId, action, data, Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> advanceTimer(UUID roomId, UUID hostId, UUID activityId,
                                                        String phase, long deadline) {
        return runJson(activity, roomId, hostId, hostId, "timer", data("id", activityId.toString(),
                "phase", phase, "deadline", deadline, "system", true,
                "nextId", UUID.randomUUID().toString()), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> submit(UUID roomId, UUID userId, UUID id, List<String> statements,
                                                 Integer oddIndex, String oddExplanation) {
        return runJson(activity, roomId, userId, userId, "submit", data(
                "id", id.toString(), "statements", statements, "oddIndex", oddIndex,
                "oddExplanation", oddExplanation), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> guess(UUID roomId, UUID userId, UUID id, Integer choice) {
        return runJson(activity, roomId, userId, userId, "guess",
                data("id", string(id), "choice", String.valueOf(choice)), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> openPoll(UUID roomId, UUID userId, String question, String optionA, String optionB,
                                                    boolean anonymous, boolean hideResultsUntilClose, Long endsAt) {
        return runJson(poll, roomId, userId, userId, "open", data("id", UUID.randomUUID().toString(), "question", question,
                "optionA", optionA, "optionB", optionB, "anonymous", anonymous,
                "hideResultsUntilClose", hideResultsUntilClose, "endsAt", endsAt), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> closeDuePoll(UUID roomId, UUID hostId, UUID pollId, long deadline) {
        return runJson(poll, roomId, hostId, hostId, "timer",
                data("id", pollId.toString(), "deadline", deadline, "system", true), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> vote(UUID roomId, UUID userId, UUID id, Engagement.Choice choice) {
        return runJson(poll, roomId, userId, userId, "vote", data("id", string(id), "choice", choice.name()), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> closePoll(UUID roomId, UUID userId, UUID id) {
        return runJson(poll, roomId, userId, userId, "close", data("id", string(id)), Engagement.Update.class);
    }

    public ActionResult<Engagement.Update> toggleMicroMic(UUID roomId, UUID userId, boolean enabled) {
        return runJson(mic, roomId, userId, userId, "toggle", Map.of("enabled", enabled), Engagement.Update.class);
    }

    public ActionResult<Engagement.Invite> invite(UUID roomId, UUID userId, UUID targetId, String note) {
        var data = new LinkedHashMap<String,Object>();
        data.put("target", targetId.toString());
        data.put("id", UUID.randomUUID().toString());
        data.put("note", note);
        return runJson(mic, roomId, userId, targetId, "invite", data, Engagement.Invite.class);
    }

    public InviteResponse respond(UUID roomId, UUID userId, UUID id, boolean accept) {
        var data = new LinkedHashMap<String, Object>();
        data.put("target", userId.toString());
        data.put("accept", accept);
        data.put("id", string(id));
        List<String> result = execute(mic, roomId, userId, userId, "respond", data);
        Outcome outcome = parseOutcome(result);
        if (outcome == Outcome.DECLINED) {
            return new InviteResponse(outcome, uuidField(result, 1), null);
        }
        if (outcome == Outcome.SEATED) {
            return new InviteResponse(outcome, null, seat(result));
        }
        return new InviteResponse(outcome, null, null);
    }

    public ActionResult<Engagement.SeatPass> microJoin(UUID roomId, UUID userId) {
        return seatResult(mic, roomId, userId, userId, "join", Map.of("target", userId.toString()));
    }

    public ActionResult<Engagement.SeatPass> promoteMicro(UUID roomId, UUID userId, UUID targetId) {
        return seatResult(mic, roomId, userId, targetId, "promote", Map.of("target", targetId.toString()));
    }

    public ActionResult<Long> extendMicro(UUID roomId, UUID userId, UUID targetId) {
        List<String> result = execute(mic, roomId, userId, targetId, "extend", Map.of("target", targetId.toString()));
        Outcome outcome = parseOutcome(result);
        return new ActionResult<>(outcome, outcome == Outcome.OK ? longField(result, 1) : null);
    }

    public Engagement.SeatPass seatPass(UUID roomId, UUID userId) {
        String encoded = connection.sync().hget(seatModesKey(roomId), userId.toString());
        if (encoded == null) return null;
        try {
            return json.readValue(encoded, Engagement.SeatPass.class);
        } catch (IOException e) {
            throw new IllegalStateException("Redis returned invalid stage pass data", e);
        }
    }

    public String hostId(UUID roomId) {
        return connection.sync().hget(metaKey(roomId), "host");
    }

    public Engagement.Snapshot snapshot(UUID roomId, UUID userId) {
        String encoded = snapshot.execute(connection.sync(), ScriptOutputType.VALUE,
                new String[]{metaKey(roomId), activityKey(roomId), activityVotesKey(roomId), pollKey(roomId), gamificationKey(roomId), progressOutboxKey(roomId), storyLinesKey(roomId)},
                userId.toString(), Long.toString(clock.millis()));
        try {
            return json.readValue(encoded, Engagement.Snapshot.class);
        } catch (IOException e) {
            throw new IllegalStateException("Redis returned invalid engagement snapshot data", e);
        }
    }

    /** Batched, atomic reads per room. All keys in each script stay in one Redis hash slot. */
    public Map<UUID, RoomDirectoryEngagement> directorySummaries(List<UUID> roomIds) {
        if (roomIds.isEmpty()) return Map.of();
        var redis = connection.async();
        var now = Long.toString(clock.millis());
        var pending = new LinkedHashMap<UUID, RedisFuture<String>>();
        for (UUID id : roomIds) {
            pending.put(id, directorySummary.executeAsync(redis, ScriptOutputType.VALUE,
                    new String[]{metaKey(id), activityKey(id), pollKey(id)}, now));
        }
        await(pending.values().toArray(RedisFuture<?>[]::new));

        var summaries = new LinkedHashMap<UUID, RoomDirectoryEngagement>();
        try {
            for (var entry : pending.entrySet()) {
                summaries.put(entry.getKey(),
                        json.readValue(entry.getValue().toCompletableFuture().join(), RoomDirectoryEngagement.class));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Redis returned an invalid directory engagement summary", e);
        }
        return summaries;
    }

    public List<Engagement.ProgressEvent> pendingProgress(UUID roomId) {
        Map<String, String> pending = connection.sync().hgetall(progressOutboxKey(roomId));
        return pending.values().stream().map(this::readProgressEvent).toList();
    }

    public void acknowledgeProgress(UUID roomId, List<Engagement.ProgressEvent> events) {
        if (events.isEmpty()) return;
        progressAck.execute(connection.sync(), ScriptOutputType.INTEGER,
                new String[]{progressOutboxKey(roomId)}, events.stream().map(Engagement.ProgressEvent::eventId)
                        .toArray(String[]::new));
    }

    private <T> ActionResult<T> runJson(LuaScript script, UUID roomId, UUID userId, UUID targetId,
                                         String action, Object data, Class<T> type) {
        List<String> result = execute(script, roomId, userId, targetId, action, data);
        Outcome outcome = parseOutcome(result);
        if (outcome != Outcome.OK) return new ActionResult<>(outcome, null);
        try {
            return new ActionResult<>(outcome, json.readValue(field(result, 1), type));
        } catch (IOException e) {
            throw new IllegalStateException("Redis returned invalid engagement data", e);
        }
    }

    private ActionResult<Engagement.SeatPass> seatResult(LuaScript script, UUID roomId, UUID userId, UUID targetId,
                                                          String action, Object data) {
        List<String> result = execute(script, roomId, userId, targetId, action, data);
        Outcome outcome = parseOutcome(result);
        return new ActionResult<>(outcome, outcome == Outcome.SEATED ? seat(result) : null);
    }

    private List<String> execute(LuaScript script, UUID roomId, UUID userId, UUID targetId,
                                 String action, Object data) {
        long now = clock.millis();
        List<?> result = script.execute(connection.sync(), ScriptOutputType.MULTI, keys(roomId, targetId),
                userId.toString(), Long.toString(now), Long.toString(now - 30000), action, write(data), roomId.toString(), RoomFeed.CHANNEL);
        return result.stream().map(String.class::cast).toList();
    }

    private static Engagement.SeatPass seat(List<String> result) {
        return new Engagement.SeatPass(longField(result, 1), longField(result, 2));
    }

    private static long longField(List<String> result, int index) {
        try {
            return Long.parseLong(field(result, index));
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Redis returned malformed engagement data", e);
        }
    }

    private static UUID uuidField(List<String> result, int index) {
        try {
            return UUID.fromString(field(result, index));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Redis returned malformed engagement data", e);
        }
    }

    private static String field(List<String> result, int index) {
        if (result.size() <= index || result.get(index) == null) {
            throw new IllegalStateException("Redis returned incomplete engagement data");
        }
        return result.get(index);
    }

    private static Outcome parseOutcome(List<String> result) {
        try {
            return Outcome.valueOf(field(result, 0));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Redis returned an unknown engagement outcome", e);
        }
    }

    private static String[] keys(UUID roomId, UUID targetId) {
        return new String[]{metaKey(roomId), presenceKey(roomId), moderatorsKey(roomId), stageKey(roomId), activityKey(roomId),
                activityVotesKey(roomId), pollKey(roomId), inviteKey(roomId, targetId),
                invitesKey(roomId), queueKey(roomId), seatModesKey(roomId), stageInvitesKey(roomId),
                stageInviteKey(roomId, targetId),
                selfMuteKey(roomId), hostMuteKey(roomId),
                inviteCooldownKey(roomId, targetId), gamificationKey(roomId), progressOutboxKey(roomId),
                storyLinesKey(roomId), queueMetaKey(roomId)};
    }

    private Engagement.ProgressEvent readProgressEvent(String value) {
        try {
            return json.readValue(value, Engagement.ProgressEvent.class);
        } catch (IOException e) {
            throw new IllegalStateException("Redis returned invalid engagement progress data", e);
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (IOException e) {
            throw new IllegalStateException("Could not serialize engagement command", e);
        }
    }

    private static Map<String, Object> data(Object... entries) {
        var values = new LinkedHashMap<String, Object>();
        for (int i = 0; i < entries.length; i += 2) values.put((String) entries[i], entries[i + 1]);
        return values;
    }

    private static String string(UUID value) {
        return value == null ? null : value.toString();
    }

    private static String metaKey(UUID id) { return roomKey(id, "engagement"); }
    private static String activityKey(UUID id) { return roomKey(id, "activity"); }
    private static String storyLinesKey(UUID id) { return roomKey(id, "story-lines"); }
    private static String queueMetaKey(UUID id) { return roomKey(id, "hand-queue:meta"); }
    private static String activityVotesKey(UUID id) { return roomKey(id, "activity-votes"); }
    private static String pollKey(UUID id) { return roomKey(id, "poll"); }
    private static String gamificationKey(UUID id) { return roomKey(id, "gamification"); }
    private static String progressOutboxKey(UUID id) { return roomKey(id, "progress-outbox"); }
    private static String invitesKey(UUID id) { return roomKey(id, "mic-invites"); }
    private static String inviteKeyPrefix(UUID id) { return roomKey(id, "mic-invite:"); }
    private static String inviteKey(UUID id, UUID user) { return roomKey(id, "mic-invite:" + user); }
    private static String inviteCooldownPrefix(UUID id) { return roomKey(id, "mic-invite-cooldown:"); }
    private static String inviteCooldownKey(UUID id, UUID user) { return roomKey(id, "mic-invite-cooldown:" + user); }
    private static String presenceKey(UUID id) { return roomKey(id, "presence"); }
    private static String stageKey(UUID id) { return roomKey(id, "stage"); }
    private static String queueKey(UUID id) { return roomKey(id, "hand-queue"); }
    private static String moderatorsKey(UUID id) { return roomKey(id, "moderators"); }
    private static String stageInvitesKey(UUID id) { return roomKey(id, "stage-invites"); }
    private static String stageInviteKey(UUID id, UUID user) { return roomKey(id, "stage-invite:" + user); }
    private static String seatModesKey(UUID id) { return roomKey(id, "seat-modes"); }
    private static String selfMuteKey(UUID id) { return roomKey(id, "selfmute"); }
    private static String hostMuteKey(UUID id) { return roomKey(id, "mic-mute"); }
}
