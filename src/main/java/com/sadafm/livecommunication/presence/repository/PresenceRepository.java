package com.sadafm.livecommunication.presence.repository;

import com.sadafm.livecommunication.shared.config.VoiceRoomProperties;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ZAddArgs;
import io.lettuce.core.KeyValue;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Who is in the room right now: ZSET {@code voiceroom:{id}:presence}, userId -> when they joined (epoch millis) until LiveKit
 * confirms their media connection, then {@link #CONNECTED}, which no staleness check ever trims. Someone who joined but never
 * connected ages out on read, so no sweeper is needed. Kicked users are kept in {@code voiceroom:{id}:banned}.
 * Also maintains {@link #USER_ROOM_KEY} for O(1) per-user active room lookup.
 */
@Singleton
public class PresenceRepository extends RedisRepository {

    private static final double CONNECTED = Long.MAX_VALUE;
    public static final String USER_ROOM_KEY = "voiceroom:user-room";

    private final Clock clock;
    private final Duration presenceTimeout;
    private final long ttlSeconds;

    public PresenceRepository(StatefulRedisConnection<String, String> connection, Clock clock, VoiceRoomProperties properties) {
        super(connection);
        this.clock = clock;
        this.presenceTimeout = properties.presenceTimeout();
        this.ttlSeconds = properties.stateTtl().toSeconds();
    }

    public boolean connected(UUID roomId, UUID userId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        String uid = userId.toString();
        RedisFuture<Long> added = redis.zadd(key(roomId), CONNECTED, uid);
        await(added, redis.expire(key(roomId), ttlSeconds), redis.hset(USER_ROOM_KEY, uid, roomId.toString()));
        return added.toCompletableFuture().join() > 0;
    }

    public boolean remove(UUID roomId, UUID userId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        String uid = userId.toString();
        RedisFuture<Long> removed = redis.zrem(key(roomId), uid);
        await(removed, redis.hdel(USER_ROOM_KEY, uid));
        return removed.toCompletableFuture().join() > 0;
    }

    /**
     * Removes a stale entry if LiveKit already confirmed them earlier (score == CONNECTED) or their join-pending timeout elapsed,
     * avoiding evicting someone mid-WebRTC handshake.
     */
    public boolean removeIfConfirmedOrExpired(UUID roomId, UUID userId) {
        Double score = connection.sync().zscore(key(roomId), userId.toString());
        if (score == null) {
            return false;
        }
        if (score >= CONNECTED || score < freshnessCutoff().toEpochMilli()) {
            return remove(roomId, userId);
        }
        return false;
    }

    public List<UUID> presentUserIds(UUID roomId) {
        return connection.sync().zrange(key(roomId), 0, -1).stream().map(UUID::fromString).toList();
    }

    public boolean isPresent(UUID roomId, UUID userId) {
        Double lastSeen = connection.sync().zscore(key(roomId), userId.toString());
        return lastSeen != null && lastSeen >= freshnessCutoff().toEpochMilli();
    }

    /**
     * Returns up to {@code limitPerRoom} currently-present user IDs per room in one pipelined Redis round trip.
     */
    public Map<UUID, List<UUID>> findPresentUsers(Collection<UUID> roomIds, int limitPerRoom) {
        if (roomIds.isEmpty() || limitPerRoom <= 0) {
            return Map.of();
        }
        Range<Double> active = Range.create((double) freshnessCutoff().toEpochMilli(), Double.POSITIVE_INFINITY);
        Limit limit = Limit.create(0, limitPerRoom);
        RedisAsyncCommands<String, String> redis = connection.async();
        Map<UUID, RedisFuture<List<String>>> pending = new LinkedHashMap<>();
        for (UUID roomId : roomIds) {
            pending.put(roomId, redis.zrevrangebyscore(key(roomId), active, limit));
        }
        await(pending.values().toArray(RedisFuture[]::new));
        Map<UUID, List<UUID>> result = new LinkedHashMap<>();
        pending.forEach((roomId, future) -> result.put(roomId,
                future.toCompletableFuture().join().stream().map(UUID::fromString).toList()));
        return result;
    }

    /**
     * Finds the first open room (from {@code openRoomIds}) in which {@code userId} is currently present.
     */
    public Optional<UUID> findActiveRoomForUser(Collection<UUID> openRoomIds, UUID userId) {
        if (openRoomIds.isEmpty()) {
            return Optional.empty();
        }
        String uid = userId.toString();
        String candidate = connection.sync().hget(USER_ROOM_KEY, uid);
        if (candidate != null) {
            UUID roomId = UUID.fromString(candidate);
            if (openRoomIds.contains(roomId) && isPresent(roomId, userId)) {
                return Optional.of(roomId);
            }
        }
        double cutoff = freshnessCutoff().toEpochMilli();
        RedisAsyncCommands<String, String> redis = connection.async();
        Map<UUID, RedisFuture<Double>> checks = new LinkedHashMap<>();
        for (UUID roomId : openRoomIds) {
            checks.put(roomId, redis.zscore(key(roomId), uid));
        }
        await(checks.values().toArray(RedisFuture[]::new));
        for (Map.Entry<UUID, RedisFuture<Double>> entry : checks.entrySet()) {
            Double score = entry.getValue().toCompletableFuture().join();
            if (score != null && score >= cutoff) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    /**
     * Batch-looks up which active room each user in {@code userIds} is currently in.
     */
    public Map<UUID, UUID> findActiveRoomsForUsers(Collection<UUID> openRoomIds, Collection<UUID> userIds) {
        if (openRoomIds.isEmpty() || userIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> openSet = new HashSet<>(openRoomIds);
        List<UUID> distinctUsers = userIds.stream().distinct().toList();
        List<KeyValue<String, String>> candidates = connection.sync()
                .hmget(USER_ROOM_KEY, distinctUsers.stream().map(UUID::toString).toArray(String[]::new));
        RedisAsyncCommands<String, String> redis = connection.async();
        Map<UUID, UUID> candidateRoomByUser = new LinkedHashMap<>();
        Map<UUID, RedisFuture<Double>> freshnessChecks = new LinkedHashMap<>();
        for (int i = 0; i < distinctUsers.size(); i++) {
            KeyValue<String, String> kv = candidates.get(i);
            if (!kv.hasValue()) {
                continue;
            }
            UUID roomId = UUID.fromString(kv.getValue());
            if (!openSet.contains(roomId)) {
                continue;
            }
            UUID uid = distinctUsers.get(i);
            candidateRoomByUser.put(uid, roomId);
            freshnessChecks.put(uid, redis.zscore(key(roomId), uid.toString()));
        }
        if (freshnessChecks.isEmpty()) {
            return Map.of();
        }
        await(freshnessChecks.values().toArray(RedisFuture[]::new));
        double cutoff = freshnessCutoff().toEpochMilli();
        Map<UUID, UUID> result = new LinkedHashMap<>();
        freshnessChecks.forEach((uid, future) -> {
            Double score = future.toCompletableFuture().join();
            if (score != null && score >= cutoff) {
                result.put(uid, candidateRoomByUser.get(uid));
            }
        });
        return result;
    }

    public void ban(UUID roomId, UUID userId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        await(redis.sadd(bannedKey(roomId), userId.toString()), redis.expire(bannedKey(roomId), ttlSeconds));
    }

    public List<UUID> excludeBanned(UUID roomId, List<UUID> candidates) {
        if (candidates.isEmpty()) return candidates;
        var ids = candidates.stream().map(UUID::toString).toArray(String[]::new);
        var banned = connection.sync().smismember(bannedKey(roomId), ids);
        var allowed = new java.util.ArrayList<UUID>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            if (!banned.get(i)) allowed.add(candidates.get(i));
        }
        return allowed;
    }

    public boolean isBanned(UUID roomId, UUID userId) {
        return connection.sync().sismember(bannedKey(roomId), userId.toString());
    }

    /**
     * Which of {@code roomIds} has {@code userId} on its banned list, in one pipelined Redis round trip.
     * Used to hide rooms a host removed the user from when building their rooms list.
     */
    public Set<UUID> findBannedRooms(UUID userId, Collection<UUID> roomIds) {
        if (roomIds.isEmpty()) {
            return Set.of();
        }
        String uid = userId.toString();
        RedisAsyncCommands<String, String> redis = connection.async();
        Map<UUID, RedisFuture<Boolean>> pending = new LinkedHashMap<>();
        for (UUID roomId : roomIds) {
            pending.put(roomId, redis.sismember(bannedKey(roomId), uid));
        }
        await(pending.values().toArray(RedisFuture[]::new));
        Set<UUID> banned = new HashSet<>();
        pending.forEach((roomId, future) -> {
            if (Boolean.TRUE.equals(future.toCompletableFuture().join())) {
                banned.add(roomId);
            }
        });
        return banned;
    }

    public long count(UUID roomId) {
        Long n = connection.sync().zcount(key(roomId),
                Range.create((double) freshnessCutoff().toEpochMilli(), Double.POSITIVE_INFINITY));
        return n == null ? 0L : n;
    }

    public void clear(UUID roomId) {
        List<String> members = connection.sync().zrange(key(roomId), 0, -1);
        RedisAsyncCommands<String, String> redis = connection.async();
        RedisFuture<Long> deleted = redis.del(key(roomId), bannedKey(roomId));
        if (!members.isEmpty()) {
            await(deleted, redis.hdel(USER_ROOM_KEY, members.toArray(String[]::new)));
        } else {
            await(deleted);
        }
    }

    /** A join that LiveKit has not confirmed within this long no longer counts as present. */
    public Instant freshnessCutoff() {
        return clock.instant().minus(presenceTimeout);
    }

    public static String bannedKey(UUID roomId) {
        return roomKey(roomId, "banned");
    }

    public static String key(UUID roomId) {
        return roomKey(roomId, "presence");
    }
}