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

    public void schedulePoll(UUID roomId, UUID pollId, long deadline, UUID hostId) {
        schedule.execute(connection.sync(), ScriptOutputType.INTEGER, pollKeys(), roomId + "|" + pollId,
                pollId + "|POLL_CLOSE|" + deadline + "|" + hostId, Long.toString(deadline));
    }

    public ClaimedTimer claim(long now) {
        String[] quizKeys = keys();
        String[] pollKeys = pollKeys();
        String[] claimKeys = {quizKeys[0], quizKeys[1], quizKeys[2], pollKeys[0], pollKeys[1], pollKeys[2]};
        List<?> result = claim.execute(connection.sync(), ScriptOutputType.MULTI, claimKeys, Long.toString(now),
                UUID.randomUUID().toString());
        if (result.size() < 4 || !"CLAIMED".equals(result.getFirst())) return null;
        boolean poll = result.size() >= 5 && "POLL".equals(result.get(4));
        String queueId = result.get(1).toString();
        String roomId = poll ? queueId.split("\\|", 2)[0] : queueId;
        String[] parts = result.get(2).toString().split("\\|", -1);
        if (parts.length != 4) {
            acknowledge(queueId, result.get(2).toString(), result.get(3).toString(), true, poll);
            throw new IllegalStateException("Redis returned a malformed engagement timer");
        }
        try {
            return new ClaimedTimer(UUID.fromString(roomId), UUID.fromString(parts[0]), parts[1],
                    Long.parseLong(parts[2]), UUID.fromString(parts[3]), result.get(2).toString(),
                    result.get(3).toString(), queueId, poll);
        } catch (IllegalArgumentException e) {
            acknowledge(queueId, result.get(2).toString(), result.get(3).toString(), true, poll);
            throw new IllegalStateException("Redis returned a malformed engagement timer", e);
        }
    }

    public void acknowledge(ClaimedTimer timer, boolean completed) {
        acknowledge(timer.queueId(), timer.plan(), timer.token(), completed, timer.poll());
    }

    private void acknowledge(String roomId, String plan, String token, boolean completed, boolean poll) {
        acknowledge.execute(connection.sync(), ScriptOutputType.INTEGER, poll ? pollKeys() : keys(), roomId, plan, token,
                completed ? "1" : "0");
    }

    private static String[] keys() {
        return new String[]{DUE_KEY, PLANS_KEY, LOCKS_KEY};
    }

    private static String[] pollKeys() {
        return new String[]{"comm:{engagement-timers}:poll-due", "comm:{engagement-timers}:poll-plans",
                "comm:{engagement-timers}:poll-locks"};
    }

    public record ClaimedTimer(UUID roomId, UUID activityId, String phase, long deadline, UUID hostId,
                               String plan, String token, String queueId, boolean poll) {}
}
