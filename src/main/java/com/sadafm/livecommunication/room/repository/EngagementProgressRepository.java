package com.sadafm.livecommunication.room.repository;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.shared.redis.LuaScript;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.core.io.ResourceResolver;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Singleton
public class EngagementProgressRepository {
    private final StatefulRedisConnection<String, String> connection;
    private final ObjectMapper json;
    private final LuaScript apply;
    private final Clock clock;

    public EngagementProgressRepository(StatefulRedisConnection<String, String> connection,
                                        ObjectMapper json, ResourceResolver resources, Clock clock) {
        this.connection = connection;
        this.json = json;
        apply = LuaScript.load(resources, "lua/engagement_progress.lua");
        this.clock = clock;
    }

    public void apply(UUID userId, List<Engagement.ProgressEvent> events) {
        if (events.isEmpty()) return;
        try {
            String payload = json.writeValueAsString(events);
            apply.execute(connection.sync(), ScriptOutputType.INTEGER, keys(userId), payload,
                    Long.toString(clock.millis()));
        } catch (IOException e) {
            throw new IllegalStateException("Could not serialize engagement progress events", e);
        }
    }

    public Map<String, String> find(UUID userId) {
        return connection.sync().hgetall(statsKey(userId));
    }

    private static String[] keys(UUID userId) {
        String prefix = "engagement-progress:{" + userId + "}:";
        return new String[]{prefix + "stats", prefix + "days", prefix + "events"};
    }

    private static String statsKey(UUID userId) {
        return keys(userId)[0];
    }
}
