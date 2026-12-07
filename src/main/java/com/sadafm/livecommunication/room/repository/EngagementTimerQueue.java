package com.sadafm.livecommunication.room.repository;

import com.sadafm.livecommunication.shared.redis.LuaScript;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.core.io.ResourceResolver;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.UUID;

@Singleton
public class EngagementTimerQueue extends RedisRepository {

    private static final String DUE_KEY = "comm:{engagement-timers}:due";
    private static final String PLANS_KEY = "comm:{engagement-timers}:plans";
    private static final String LOCKS_KEY = "comm:{engagement-timers}:locks";

    private final LuaScript schedule;
    private final LuaScript claim;
    private final LuaScript acknowledge;

    public EngagementTimerQueue(StatefulRedisConnection<String, String> connection, ResourceResolver resources) {
        super(connection);
        schedule = LuaScript.load(resources, "lua/engagement_timer_schedule.lua");
        claim = LuaScript.load(resources, "lua/engagement_timer_claim.lua");
        acknowledge = LuaScript.load(resources, "lua/engagement_timer_ack.lua");
    }

    public void schedule(UUID roomId, UUID activityId, String phase, long deadline, UUID hostId) {
        String plan = activityId + "|" + phase + "|" + deadline + "|" + hostId;
        schedule.execute(connection.sync(), ScriptOutputType.INTEGER, keys(), roomId.toString(), plan,
                Long.toString(deadline));
    }

    public void remove(UUID roomId) {
        schedule.execute(connection.sync(), ScriptOutputType.INTEGER, keys(), roomId.toString(), "", "0");
    }

    public ClaimedTimer claim(long now) {
        List<?> result = claim.execute(connection.sync(), ScriptOutputType.MULTI, keys(), Long.toString(now),
                UUID.randomUUID().toString());
        if (result.size() < 4 || !"CLAIMED".equals(result.getFirst())) return null;
        String roomId = result.get(1).toString();
        String[] parts = result.get(2).toString().split("\\|", -1);
        if (parts.length != 4) {
            acknowledge(roomId, result.get(2).toString(), result.get(3).toString(), true);
            throw new IllegalStateException("Redis returned a malformed engagement timer");
        }
        try {
            return new ClaimedTimer(UUID.fromString(roomId), UUID.fromString(parts[0]), parts[1],
                    Long.parseLong(parts[2]), UUID.fromString(parts[3]), result.get(2).toString(),
                    result.get(3).toString());
        } catch (IllegalArgumentException e) {
            acknowledge(roomId, result.get(2).toString(), result.get(3).toString(), true);
            throw new IllegalStateException("Redis returned a malformed engagement timer", e);
        }
    }

    public void acknowledge(ClaimedTimer timer, boolean completed) {
        acknowledge(timer.roomId().toString(), timer.plan(), timer.token(), completed);
    }

    private void acknowledge(String roomId, String plan, String token, boolean completed) {
        acknowledge.execute(connection.sync(), ScriptOutputType.INTEGER, keys(), roomId, plan, token,
                completed ? "1" : "0");
    }

    private static String[] keys() {
        return new String[]{DUE_KEY, PLANS_KEY, LOCKS_KEY};
    }

    public record ClaimedTimer(UUID roomId, UUID activityId, String phase, long deadline, UUID hostId,
                               String plan, String token) {}
}
