package com.jtalk.livecommunication.repository;

import com.jtalk.livecommunication.config.VoiceRoomProperties;
import com.jtalk.livecommunication.domain.model.StageState;
import io.lettuce.core.Range;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;
import io.micronaut.core.io.ResourceResolver;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage state in Redis. Keys share the {@code {roomId}} hash tag so multi-key Lua scripts stay valid on Redis Cluster.
 * <ul>
 *   <li>{@code voiceroom:{id}:stage} - ZSET userId -> seated-at millis (the host is seated at creation)</li>
 *   <li>{@code voiceroom:{id}:hand-queue} - ZSET userId -> raised-at millis (FIFO)</li>
 *   <li>{@code voiceroom:{id}:stage-invites} - ZSET userId -> expires-at millis</li>
 *   <li>{@code voiceroom:{id}:stage-invite:{userId}} - expiring key carrying inviterId for keyspace expiry events</li>
 * </ul>
 */
@Singleton
public class StageRepository extends RedisRepository {

    public record InviteKey(UUID roomId, UUID userId) {}

    private static final Pattern INVITE_KEY_PATTERN = Pattern.compile("^voiceroom:\\{([^}]+)\\}:stage-invite:(.+)$");

    private final Clock clock;
    private final String ttlSeconds;
    private final long inviteTtlMillis;
    private final String inviteTtlSeconds;
    private final LuaScript raiseHandScript;
    private final LuaScript claimSeatScript;
    private final LuaScript inviteScript;
    private final LuaScript acceptInviteScript;
    private final LuaScript releaseAndPromoteScript;

    public StageRepository(StatefulRedisConnection<String, String> connection,
                           Clock clock,
                           VoiceRoomProperties properties,
                           ResourceResolver resources) {
        super(connection);
        this.clock = clock;
        this.ttlSeconds = Long.toString(properties.stateTtl().toSeconds());
        this.inviteTtlMillis = properties.stageInviteTtl().toMillis();
        this.inviteTtlSeconds = Long.toString(Math.max(1L, properties.stageInviteTtl().toSeconds()));
        this.raiseHandScript = LuaScript.load(resources, "lua/raise_hand.lua");
        this.claimSeatScript = LuaScript.load(resources, "lua/claim_stage_seat.lua");
        this.inviteScript = LuaScript.load(resources, "lua/invite_to_stage.lua");
        this.acceptInviteScript = LuaScript.load(resources, "lua/accept_stage_invite.lua");
        this.releaseAndPromoteScript = LuaScript.load(resources, "lua/release_and_promote.lua");
    }

    public void initializeStage(UUID roomId, UUID hostId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        await(redis.zadd(stageKey(roomId), clock.millis(), hostId.toString()), redis.expire(stageKey(roomId), Long.parseLong(ttlSeconds)));
    }

    /** Adds the user to the queue if not already queued. Returns the new 1-based position, 0 if already queued, -1 if already on stage, or -2 if a moderator. */
    public int raiseHand(UUID roomId, UUID userId) {
        Long position = raiseHandScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), queueKey(roomId), moderatorsKey(roomId)},
                userId.toString(), nowMillis(), ttlSeconds);
        return position.intValue();
    }

    public boolean removeHandRaise(UUID roomId, UUID userId) {
        return redis().zrem(queueKey(roomId), userId.toString()) > 0;
    }

    /** Atomically takes a free seat (and leaves the queue). Returns false if the stage is full. */
    public boolean tryClaimStageSeat(UUID roomId, UUID userId, int maxSeats) {
        Long result = claimSeatScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), queueKey(roomId), invitesKey(roomId), inviteKey(roomId, userId)},
                userId.toString(), Integer.toString(maxSeats), nowMillis(), ttlSeconds);
        return result != 0;
    }

    /** Atomically creates a stage invite. Returns 1 = invited, 0 = stage full, -1 = already on stage, -2 = invite already pending. */
    public int inviteToStage(UUID roomId, UUID inviterId, UUID targetUserId, int maxSeats) {
        long now = clock.millis();
        long expiresAt = now + inviteTtlMillis;
        Long result = inviteScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), invitesKey(roomId), inviteKey(roomId, targetUserId)},
                targetUserId.toString(), Integer.toString(maxSeats), Long.toString(now), Long.toString(expiresAt),
                inviteTtlSeconds, ttlSeconds, inviterId.toString());
        return result.intValue();
    }

    /** Atomically accepts an invite and takes a stage seat. Returns 2 = seated, 1 = already seated, 0 = stage full, -1 = missing/expired. */
    public int acceptStageInvite(UUID roomId, UUID userId, int maxSeats) {
        Long result = acceptInviteScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), queueKey(roomId), invitesKey(roomId), inviteKey(roomId, userId)},
                userId.toString(), Integer.toString(maxSeats), nowMillis(), ttlSeconds);
        return result.intValue();
    }

    public boolean cancelInvite(UUID roomId, UUID userId) {
        String id = userId.toString();
        RedisAsyncCommands<String, String> async = connection.async();
        RedisFuture<Long> removedFromZset = async.zrem(invitesKey(roomId), id);
        RedisFuture<Long> removedKey = async.del(inviteKey(roomId, userId));
        await(removedFromZset, removedKey);
        return removedFromZset.toCompletableFuture().join() > 0 || removedKey.toCompletableFuture().join() > 0;
    }

    public boolean removeExpiredInvite(UUID roomId, UUID userId) {
        return redis().zrem(invitesKey(roomId), userId.toString()) > 0;
    }

    public boolean pruneInvitesIfFull(UUID roomId, int maxSeats) {
        Long speakers = redis().zcard(stageKey(roomId));
        if (speakers != null && speakers >= maxSeats) {
            return redis().del(invitesKey(roomId)) > 0;
        }
        return false;
    }

    /** Frees the user's seat without auto-promoting anyone from the hand-raise queue. */
    public boolean releaseSeatOnly(UUID roomId, UUID userId) {
        return redis().zrem(stageKey(roomId), userId.toString()) > 0;
    }

    /** Frees the user's seat and, atomically, seats the longest-waiting hand-raiser; returns who was seated. */
    public Optional<UUID> releaseAndPromoteNext(UUID roomId, UUID userId) {
        String promoted = releaseAndPromoteScript.execute(redis(), ScriptOutputType.VALUE,
                new String[]{stageKey(roomId), queueKey(roomId)},
                userId.toString(), nowMillis(), ttlSeconds);
        return Optional.ofNullable(promoted).map(UUID::fromString);
    }

    public boolean addModerator(UUID roomId, UUID userId) {
        String key = moderatorsKey(roomId);
        RedisAsyncCommands<String, String> async = connection.async();
        RedisFuture<Long> added = async.sadd(key, userId.toString());
        await(added, async.expire(key, Long.parseLong(ttlSeconds)));
        return added.toCompletableFuture().join() > 0;
    }

    public boolean removeModerator(UUID roomId, UUID userId) {
        return redis().srem(moderatorsKey(roomId), userId.toString()) > 0;
    }

    public boolean isModerator(UUID roomId, UUID userId) {
        return Boolean.TRUE.equals(redis().sismember(moderatorsKey(roomId), userId.toString()));
    }

    public Set<UUID> moderators(UUID roomId) {
        return redis().smembers(moderatorsKey(roomId)).stream().map(UUID::fromString).collect(java.util.stream.Collectors.toSet());
    }

    public boolean isOnStage(UUID roomId, UUID userId) {
        return redis().zscore(stageKey(roomId), userId.toString()) != null;
    }

    public void muteByHost(UUID roomId, UUID userId) {
        String key = micMuteKey(roomId);
        RedisAsyncCommands<String, String> async = connection.async();
        await(async.sadd(key, userId.toString()), async.expire(key, Long.parseLong(ttlSeconds)));
    }

    public boolean unmuteByHost(UUID roomId, UUID userId) {
        Long removed = redis().srem(micMuteKey(roomId), userId.toString());
        return removed != null && removed > 0;
    }

    public StageState snapshot(UUID roomId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        RedisFuture<List<String>> speakers = redis.zrange(stageKey(roomId), 0, -1);
        RedisFuture<List<String>> queue = redis.zrange(queueKey(roomId), 0, -1);
        RedisFuture<Set<String>> mods = redis.smembers(moderatorsKey(roomId));
        RedisFuture<Set<String>> muted = redis.smembers(micMuteKey(roomId));
        RedisFuture<List<String>> invites = redis.zrangebyscore(
                invitesKey(roomId),
                Range.create((double) clock.millis(), Double.POSITIVE_INFINITY));
        await(speakers, queue, mods, muted, invites);
        List<UUID> speakerIds = speakers.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> queueIds = queue.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> modIds = mods.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> hostMutedIds = muted.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> inviteIds = invites.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        return new StageState(speakerIds, queueIds, modIds, hostMutedIds, inviteIds);
    }

    static String micMuteKey(UUID roomId) {
        return roomKey(roomId, "micmute");
    }

    public void setSelfMuted(UUID roomId, UUID userId, boolean muted) {
        String key = selfMuteKey(roomId);
        if (muted) {
            RedisAsyncCommands<String, String> async = connection.async();
            await(async.sadd(key, userId.toString()), async.expire(key, Long.parseLong(ttlSeconds)));
        } else {
            redis().srem(key, userId.toString());
        }
    }

    public record MuteState(boolean selfMuted, boolean hostMuted) {
    }

    public MuteState muteState(UUID roomId, UUID userId) {
        String id = userId.toString();
        RedisAsyncCommands<String, String> async = connection.async();
        RedisFuture<Boolean> selfMuted = async.sismember(selfMuteKey(roomId), id);
        RedisFuture<Boolean> hostMuted = async.sismember(micMuteKey(roomId), id);
        await(selfMuted, hostMuted);
        return new MuteState(
                Boolean.TRUE.equals(selfMuted.toCompletableFuture().join()),
                Boolean.TRUE.equals(hostMuted.toCompletableFuture().join()));
    }

    public void clearUserMuteStates(UUID roomId, UUID userId) {
        String id = userId.toString();
        RedisAsyncCommands<String, String> async = connection.async();
        await(async.srem(selfMuteKey(roomId), id), async.srem(micMuteKey(roomId), id));
    }

    public void clear(UUID roomId) {
        List<String> invited = redis().zrange(invitesKey(roomId), 0, -1);
        List<String> keys = new ArrayList<>();
        keys.add(stageKey(roomId));
        keys.add(queueKey(roomId));
        keys.add(invitesKey(roomId));
        keys.add(micMuteKey(roomId));
        keys.add(selfMuteKey(roomId));
        keys.add(moderatorsKey(roomId));
        for (String id : invited) {
            keys.add(inviteKey(roomId, UUID.fromString(id)));
        }
        redis().del(keys.toArray(String[]::new));
    }

    public static Optional<InviteKey> parseInviteKey(String expiredKey) {
        Matcher matcher = INVITE_KEY_PATTERN.matcher(expiredKey);
        return matcher.matches()
                ? Optional.of(new InviteKey(UUID.fromString(matcher.group(1)), UUID.fromString(matcher.group(2))))
                : Optional.empty();
    }

    static String moderatorsKey(UUID roomId) {
        return roomKey(roomId, "moderators");
    }

    private static String selfMuteKey(UUID roomId) {
        return roomKey(roomId, "selfmute");
    }

    private RedisCommands<String, String> redis() {
        return connection.sync();
    }

    private String nowMillis() {
        return Long.toString(clock.millis());
    }

    static String stageKey(UUID roomId) {
        return roomKey(roomId, "stage");
    }

    static String queueKey(UUID roomId) {
        return roomKey(roomId, "hand-queue");
    }

    static String invitesKey(UUID roomId) {
        return roomKey(roomId, "stage-invites");
    }

    static String inviteKey(UUID roomId, UUID userId) {
        return roomKey(roomId, "stage-invite:" + userId);
    }
}