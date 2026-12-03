package com.sadafm.livecommunication.room.repository;

import io.micronaut.serde.ObjectMapper;

import java.io.IOException;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.shared.redis.LuaScript;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.core.io.ResourceResolver;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Singleton
public class EngagementRepository extends RedisRepository {
    private final Clock clock;
    private final ObjectMapper json;
    private final LuaScript settings;
    private final LuaScript clear;
    private final LuaScript activity;
    private final LuaScript poll;
    private final LuaScript mic;
    private final LuaScript snapshot;

    public EngagementRepository(StatefulRedisConnection<String, String> connection, Clock clock, ObjectMapper json,
                                ResourceResolver resources) {
        super(connection);
        this.clock = clock;
        this.json = json;
        settings = LuaScript.load(resources, "lua/engagement_room_settings.lua");
        clear = LuaScript.load(resources, "lua/clear_room_engagement.lua");
        activity = LuaScript.load(resources, "lua/engagement_guard.lua", "lua/engagement_activity_actions.lua");
        poll = LuaScript.load(resources, "lua/engagement_guard.lua", "lua/engagement_poll_actions.lua");
        mic = LuaScript.load(resources, "lua/stage_seat_functions.lua", "lua/engagement_guard.lua", "lua/room_mic_pass.lua");
        snapshot = LuaScript.load(resources, "lua/engagement_snapshot.lua");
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
                new String[]{metaKey(roomId), invitesKey(roomId), activityKey(roomId), activityVotesKey(roomId), pollKey(roomId), seatModesKey(roomId)},
                inviteKeyPrefix(roomId), inviteCooldownPrefix(roomId));
    }

    public Engagement.Update start(UUID roomId, UUID userId, Engagement.Mode type, String prompt, String stem,
                                   UUID speakerUserId, Integer durationSeconds, List<String> statements, Integer oddIndex) {
        var data = new java.util.LinkedHashMap<String,Object>();
        data.put("id", UUID.randomUUID().toString());
        data.put("type", type.name());
        data.put("prompt", type == Engagement.Mode.FINISH_SENTENCE ? stem : prompt);
        data.put("durationSeconds", durationSeconds);
        data.put("speakerUserId", string(speakerUserId));
        data.put("statements", statements);
        data.put("oddIndex", oddIndex);
        return run(activity, roomId, userId, "start", data, Engagement.Update.class);
    }

    public Engagement.Update activity(UUID roomId, UUID userId, String action, UUID id, UUID speakerUserId) {
        var data = new java.util.LinkedHashMap<String,Object>();
        data.put("id", string(id));
        data.put("speakerUserId", string(speakerUserId));
        return run(activity, roomId, userId, action, data, Engagement.Update.class);
    }

    public Engagement.Update submit(UUID roomId, UUID userId, UUID id, List<String> statements, Integer oddIndex) {
        return run(activity, roomId, userId, "submit", data(
                "id", id.toString(), "statements", statements, "oddIndex", oddIndex), Engagement.Update.class);
    }

    public void guess(UUID roomId, UUID userId, UUID id, Integer choice) {
        run(activity, roomId, userId, "guess", data("id", string(id), "choice", String.valueOf(choice)), String.class);
    }

    public Engagement.Update openPoll(UUID roomId, UUID userId, String question, String optionA, String optionB) {
        return run(poll, roomId, userId, "open", java.util.Map.of("id", UUID.randomUUID().toString(), "question", question,
                "optionA", optionA, "optionB", optionB), Engagement.Update.class);
    }

    public Engagement.Update vote(UUID roomId, UUID userId, UUID id, Engagement.Choice choice) {
        return run(poll, roomId, userId, "vote", data("id", string(id), "choice", choice.name()), Engagement.Update.class);
    }

    public Engagement.Update closePoll(UUID roomId, UUID userId, UUID id) {
        return run(poll, roomId, userId, "close", data("id", string(id)), Engagement.Update.class);
    }

    public Engagement.Update toggleMicroMic(UUID roomId, UUID userId, boolean enabled) {
        return run(mic, roomId, userId, "toggle", java.util.Map.of("enabled", enabled), Engagement.Update.class);
    }

    public Engagement.Invite invite(UUID roomId, UUID userId, UUID targetId, String note) {
        var data = new java.util.LinkedHashMap<String,Object>();
        data.put("target", targetId.toString());
        data.put("id", UUID.randomUUID().toString());
        data.put("note", note);
        return run(mic, roomId, userId, "invite", data, Engagement.Invite.class);
    }

    public String[] respond(UUID roomId, UUID userId, UUID id, boolean accept) {
        var data = new java.util.LinkedHashMap<String,Object>();
        data.put("target", userId.toString());
        data.put("accept", accept);
        data.put("id", string(id));
        return response(mic, roomId, userId, "respond", data);
    }

    public String[] microJoin(UUID roomId, UUID userId) {
        return response(mic, roomId, userId, "join", java.util.Map.of("target", userId.toString()));
    }

    public String[] promoteMicro(UUID roomId, UUID userId, UUID targetId) {
        return response(mic, roomId, userId, "promote", java.util.Map.of("target", targetId.toString()));
    }

    public String extendMicro(UUID roomId, UUID userId, UUID targetId) {
        return run(mic, roomId, userId, "extend", java.util.Map.of("target", targetId.toString()), String.class);
    }

    public Engagement.SeatPass seatPass(UUID roomId, UUID userId) {
        String encoded = connection.sync().hget(seatModesKey(roomId), userId.toString());
        if (encoded == null) return null;
        try {
            return json.readValue(encoded, Engagement.SeatPass.class);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String hostId(UUID roomId) {
        return connection.sync().hget(metaKey(roomId), "host");
    }

    public Engagement.Snapshot snapshot(UUID roomId, UUID userId) {
        String encoded = snapshot.execute(connection.sync(), ScriptOutputType.VALUE,
                new String[]{metaKey(roomId), activityKey(roomId), activityVotesKey(roomId), pollKey(roomId)},
                userId.toString(), Long.toString(clock.millis()));
        try {
            return json.readValue(encoded, Engagement.Snapshot.class);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T run(LuaScript script, UUID roomId, UUID userId, String action, Object data, Class<T> type) {
        String[] result = response(script, roomId, userId, action, data);
        if (!"OK".equals(result[0]) && !"VOTED".equals(result[0])) {
            throw problem(result[0]);
        }
        if (type == String.class) return result.length > 1 ? type.cast(result[1]) : null;
        try {
            return json.readValue(result.length > 1 ? result[1] : "{}", type);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String[] response(LuaScript script, UUID roomId, UUID userId, String action, Object data) {
        UUID targetId = data instanceof java.util.Map<?, ?> map && map.get("target") instanceof String id ? UUID.fromString(id) : userId;
        List<?> result = script.execute(connection.sync(), ScriptOutputType.MULTI, keys(roomId, targetId),
                userId.toString(), Long.toString(clock.millis()), Long.toString(clock.millis() - 30000),
                action, write(data));
        return result.stream().map(String.class::cast).toArray(String[]::new);
    }

    private static String[] keys(UUID roomId, UUID targetId) {
        return new String[]{metaKey(roomId), presenceKey(roomId), moderatorsKey(roomId), stageKey(roomId), activityKey(roomId),
                activityVotesKey(roomId), pollKey(roomId), inviteKey(roomId, targetId),
                invitesKey(roomId), queueKey(roomId), seatModesKey(roomId), stageInvitesKey(roomId),
                stageInviteKey(roomId, targetId),
                selfMuteKey(roomId), hostMuteKey(roomId),
                inviteCooldownKey(roomId, targetId)};
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static java.util.Map<String, Object> data(Object... entries) {
        var values = new java.util.LinkedHashMap<String,Object>();
        for (int i = 0; i < entries.length; i += 2) values.put((String) entries[i], entries[i + 1]);
        return values;
    }

    private static String string(UUID value) {
        return value == null ? null : value.toString();
    }

    private static RuntimeException problem(String outcome) {
        return switch (outcome) {
            case "FORBIDDEN" -> com.sadafm.livecommunication.shared.config.ProblemType.NOT_ROOM_MODERATOR.because("Only a room moderator can do this");
            case "HOST_ONLY" -> com.sadafm.livecommunication.shared.config.ProblemType.NOT_ROOM_HOST.because("Only the host can set an activity duration");
            case "NOT_IN_ROOM", "ABSENT" -> com.sadafm.livecommunication.shared.config.ProblemType.NOT_IN_ROOM.because("Participant is not currently in the room");
            case "NOT_SEATED" -> com.sadafm.livecommunication.shared.config.ProblemType.NOT_IN_ROOM.because("The selected participant is not on stage");
            case "FULL" -> com.sadafm.livecommunication.shared.config.ProblemType.STAGE_FULL.because("All stage seats are taken");
            case "ON_STAGE" -> com.sadafm.livecommunication.shared.config.ProblemType.ALREADY_ON_STAGE.because("The selected participant is already on stage");
            case "TOO_FAST" -> com.sadafm.livecommunication.shared.config.ProblemType.MIC_INVITE_TOO_FAST.because("This listener has already received a mic invite recently");
            case "ROUND_CHANGED" -> com.sadafm.livecommunication.shared.config.ProblemType.ACTIVITY_NOT_FOUND.because("The activity has changed or ended");
            case "NO_INVITE" -> com.sadafm.livecommunication.shared.config.ProblemType.MIC_INVITE_NOT_FOUND.because("The mic invite has expired");
            case "ROOM_CLOSED" -> com.sadafm.livecommunication.shared.config.ProblemType.VOICE_ROOM_NOT_FOUND.because("Room is closed");
            default -> com.sadafm.livecommunication.shared.config.ProblemType.INVALID_INPUT.because("The room action could not be completed");
        };
    }

    private static String metaKey(UUID id) { return roomKey(id, "engagement"); }
    private static String activityKey(UUID id) { return roomKey(id, "activity"); }
    private static String activityVotesKey(UUID id) { return roomKey(id, "activity-votes"); }
    private static String pollKey(UUID id) { return roomKey(id, "poll"); }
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
