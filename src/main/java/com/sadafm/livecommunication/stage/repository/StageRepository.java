package com.sadafm.livecommunication.stage.repository;

import com.sadafm.livecommunication.shared.config.VoiceRoomProperties;
import com.sadafm.livecommunication.shared.redis.LuaScript;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import com.sadafm.livecommunication.room.domain.Engagement.SeatMode;
import com.sadafm.livecommunication.stage.domain.QueueEntry;
import com.sadafm.livecommunication.stage.domain.StageInviteInfo;
import com.sadafm.livecommunication.stage.dto.request.QueueJoinRequest;
import com.sadafm.livecommunication.stage.dto.response.QueueEntryResponse;
import com.sadafm.livecommunication.stage.domain.StageState;
import io.lettuce.core.KeyValue;
import io.lettuce.core.Range;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScoredValue;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.io.ResourceResolver;
import jakarta.inject.Singleton;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage state in Redis. Keys share the {@code {roomId}} hash tag so multi-key Lua scripts stay valid on Redis Cluster.
 */
@Singleton
public class StageRepository extends RedisRepository {

    public record InviteKey(UUID roomId, UUID userId) {}
    public record MicrophoneState(List<UUID> speakers, Set<UUID> hostMuted) {
        public MicrophoneState {
            speakers = List.copyOf(speakers);
            hostMuted = Set.copyOf(hostMuted);
        }
    }

    public enum HandRaiseOutcome { QUEUED, ALREADY_QUEUED, ALREADY_ON_STAGE, MODERATOR }

    public enum InviteOutcome { INVITED, STAGE_FULL, ALREADY_ON_STAGE, ALREADY_PENDING }

    public enum InviteAcceptanceOutcome { EXPIRED, STAGE_FULL, ALREADY_SEATED, SEATED }

    /** Result of atomically freeing a seat and seating the queue head, if any. */
    public record PromotedFromQueue(UUID userId, SeatMode requestedMode) {}

    private static final Pattern INVITE_KEY_PATTERN = Pattern.compile("^voiceroom:\\{([^}]+)\\}:stage-invite:(.+)$");

    private final Clock clock;
    private final String ttlSeconds;
    private final long inviteTtlMillis;
    private final String inviteTtlSeconds;
    private final LuaScript queueJoinScript;
    private final LuaScript claimSeatScript;
    private final LuaScript inviteScript;
    private final LuaScript acceptInviteScript;
    private final LuaScript cancelInviteScript;
    private final LuaScript clearRequestsScript;
    private final LuaScript queueReleaseAndPromoteScript;

    public StageRepository(StatefulRedisConnection<String, String> connection,
                           Clock clock,
                           VoiceRoomProperties properties,
                           ResourceResolver resources) {
        super(connection);
        this.clock = clock;
        this.ttlSeconds = Long.toString(properties.stateTtl().toSeconds());
        this.inviteTtlMillis = properties.stageInviteTtl().toMillis();
        this.inviteTtlSeconds = Long.toString(Math.max(1L, properties.stageInviteTtl().toSeconds()));
        this.queueJoinScript = LuaScript.load(resources, "lua/queue_join.lua");
        this.claimSeatScript = LuaScript.load(resources, "lua/stage_seat_functions.lua", "lua/claim_stage_seat.lua");
        this.inviteScript = LuaScript.load(resources, "lua/invite_to_stage.lua");
        this.acceptInviteScript = LuaScript.load(resources, "lua/stage_seat_functions.lua", "lua/accept_stage_invite.lua");
        this.cancelInviteScript = LuaScript.load(resources, "lua/cancel_stage_invite.lua");
        this.clearRequestsScript = LuaScript.load(resources, "lua/clear_stage_requests.lua");
        this.queueReleaseAndPromoteScript = LuaScript.load(resources, "lua/queue_release_and_promote.lua");
    }

    public void initializeStage(UUID roomId, UUID hostId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        await(redis.zadd(stageKey(roomId), clock.millis(), hostId.toString()), redis.expire(stageKey(roomId), Long.parseLong(ttlSeconds)));
    }

    public HandRaiseOutcome raiseHand(UUID roomId, UUID userId, @Nullable QueueJoinRequest request) {
        SeatMode mode = request == null ? SeatMode.STANDARD : request.modeOrStandard();
        String intent = request == null || request.intent() == null ? "" : request.intent().name();
        String share = request != null && request.shareIntentOrFalse() ? "1" : "0";
        Long position = queueJoinScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), queueKey(roomId), queueMetaKey(roomId), moderatorsKey(roomId)},
                userId.toString(), nowMillis(), ttlSeconds, mode.name(), intent, share);
        return switch (Math.toIntExact(position)) {
            case 0 -> HandRaiseOutcome.ALREADY_QUEUED;
            case -1 -> HandRaiseOutcome.ALREADY_ON_STAGE;
            case -2 -> HandRaiseOutcome.MODERATOR;
            default -> {
                if (position > 0) yield HandRaiseOutcome.QUEUED;
                throw new IllegalStateException("Unexpected hand raise outcome: " + position);
            }
        };
    }

    public HandRaiseOutcome raiseHand(UUID roomId, UUID userId) {
        return raiseHand(roomId, userId, null);
    }

    public boolean removeHandRaise(UUID roomId, UUID userId) {
        boolean removed = redis().zrem(queueKey(roomId), userId.toString()) > 0;
        redis().hdel(queueMetaKey(roomId), userId.toString());
        return removed;
    }

    /** Queue entries in order, with their stored intent/mode (unfiltered). */
    public List<QueueEntry> queueEntries(UUID roomId) {
        List<String> queue = redis().zrange(queueKey(roomId), 0, -1);
        Map<String, String> meta = redis().hgetall(queueMetaKey(roomId));
        return queueEntries(queue, meta);
    }

    public Optional<QueueEntry> queueEntry(UUID roomId, UUID userId) {
        Long rank = redis().zrank(queueKey(roomId), userId.toString());
        if (rank == null) return Optional.empty();
        String meta = redis().hget(queueMetaKey(roomId), userId.toString());
        return Optional.of(parseQueueEntry(userId, rank.intValue() + 1, meta));
    }

    static List<QueueEntry> queueEntries(List<String> queue, Map<String, String> meta) {
        List<QueueEntry> entries = new ArrayList<>(queue.size());
        for (int i = 0; i < queue.size(); i++) {
            UUID userId = UUID.fromString(queue.get(i));
            entries.add(parseQueueEntry(userId, i + 1, meta.get(queue.get(i))));
        }
        return entries;
    }

    /** Parses the {@code MODE|INTENT|SHARE} meta value; absent/legacy = STANDARD, no intent. */
    public static QueueEntry parseQueueEntry(UUID userId, int position, @Nullable String meta) {
        SeatMode mode = SeatMode.STANDARD;
        QueueEntry.Intent intent = null;
        boolean share = false;
        if (meta != null && !meta.isBlank()) {
            String[] parts = meta.split("\\|", -1);
            if (parts.length > 0 && !parts[0].isBlank()) {
                try { mode = SeatMode.valueOf(parts[0]); } catch (IllegalArgumentException ignored) { }
            }
            if (parts.length > 1 && !parts[1].isBlank()) {
                try { intent = QueueEntry.Intent.valueOf(parts[1]); } catch (IllegalArgumentException ignored) { }
            }
            share = parts.length > 2 && "1".equals(parts[2]);
        }
        return new QueueEntry(userId, position, intent, mode, share);
    }

    public boolean isQueued(UUID roomId, UUID userId) {
        return redis().zscore(queueKey(roomId), userId.toString()) != null;
    }

    public List<UUID> speakerIds(UUID roomId) {
        return redis().zrange(stageKey(roomId), 0, -1).stream().map(UUID::fromString).toList();
    }

    public MicrophoneState microphoneState(UUID roomId) {
        RedisAsyncCommands<String, String> async = connection.async();
        RedisFuture<List<String>> speakers = async.zrange(stageKey(roomId), 0, -1);
        RedisFuture<Set<String>> muted = async.smembers(micMuteKey(roomId));
        await(speakers, muted);
        return new MicrophoneState(
                speakers.toCompletableFuture().join().stream().map(UUID::fromString).toList(),
                muted.toCompletableFuture().join().stream().map(UUID::fromString).collect(Collectors.toSet()));
    }

    public List<UUID> handQueueIds(UUID roomId) {
        return redis().zrange(queueKey(roomId), 0, -1).stream().map(UUID::fromString).toList();
    }

    public List<UUID> pendingInviteUserIds(UUID roomId) {
        return redis().zrange(invitesKey(roomId), 0, -1).stream().map(UUID::fromString).toList();
    }

    public Optional<Long> seatJoinedAtMillis(UUID roomId, UUID userId) {
        Double score = redis().zscore(stageKey(roomId), userId.toString());
        return score == null ? Optional.empty() : Optional.of(score.longValue());
    }

    /** Atomically takes a free seat (and leaves the queue). Returns false if the stage is full. */
    public boolean tryClaimStageSeat(UUID roomId, UUID userId, int maxSeats) {
        Long result = claimSeatScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), queueKey(roomId), invitesKey(roomId), inviteKey(roomId, userId), seatModesKey(roomId), queueMetaKey(roomId)},
                userId.toString(), Integer.toString(maxSeats), nowMillis(), ttlSeconds);
        return result != 0;
    }

    public InviteOutcome inviteToStage(UUID roomId, UUID inviterId, UUID targetUserId, int maxSeats) {
        long now = clock.millis();
        long expiresAt = now + inviteTtlMillis;
        String inviteMeta = UUID.randomUUID() + "|" + inviterId;
        Long result = inviteScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), invitesKey(roomId), inviteKey(roomId, targetUserId)},
                targetUserId.toString(), Integer.toString(maxSeats), Long.toString(now), Long.toString(expiresAt),
                inviteTtlSeconds, ttlSeconds, inviteMeta);
        return switch (Math.toIntExact(result)) {
            case 1 -> InviteOutcome.INVITED;
            case 0 -> InviteOutcome.STAGE_FULL;
            case -1 -> InviteOutcome.ALREADY_ON_STAGE;
            case -2 -> InviteOutcome.ALREADY_PENDING;
            default -> throw new IllegalStateException("Unexpected stage invite outcome: " + result);
        };
    }

    public InviteAcceptanceOutcome acceptStageInvite(UUID roomId, UUID userId, int maxSeats) {
        Long result = acceptInviteScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{stageKey(roomId), queueKey(roomId), invitesKey(roomId), inviteKey(roomId, userId), seatModesKey(roomId), queueMetaKey(roomId)},
                userId.toString(), Integer.toString(maxSeats), nowMillis(), ttlSeconds);
        return switch (Math.toIntExact(result)) {
            case 2 -> InviteAcceptanceOutcome.SEATED;
            case 1 -> InviteAcceptanceOutcome.ALREADY_SEATED;
            case 0 -> InviteAcceptanceOutcome.STAGE_FULL;
            case -1 -> InviteAcceptanceOutcome.EXPIRED;
            default -> throw new IllegalStateException("Unexpected stage invite acceptance outcome: " + result);
        };
    }

    public boolean cancelInvite(UUID roomId, UUID userId) {
        Long removed = cancelInviteScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{invitesKey(roomId), inviteKey(roomId, userId)}, userId.toString());
        return removed > 0;
    }

    /** Removes any stale raised hand and pending stage invite for the user. */
    public boolean clearStageRequestsForUser(UUID roomId, UUID userId) {
        Long removed = clearRequestsScript.execute(redis(), ScriptOutputType.INTEGER,
                new String[]{queueKey(roomId), invitesKey(roomId), inviteKey(roomId, userId), queueMetaKey(roomId)}, userId.toString());
        return removed > 0;
    }

    public boolean removeExpiredInvite(UUID roomId, UUID userId) {
        return redis().zrem(invitesKey(roomId), userId.toString()) > 0;
    }

    public boolean pruneInvitesIfFull(UUID roomId, int maxSeats) {
        Long speakers = redis().zcard(stageKey(roomId));
        if (speakers != null && speakers >= maxSeats) {
            List<String> invited = redis().zrange(invitesKey(roomId), 0, -1);
            List<String> keys = new ArrayList<>(invited.size() + 1);
            keys.add(invitesKey(roomId));
            for (String uid : invited) {
                keys.add(inviteKey(roomId, UUID.fromString(uid)));
            }
            Long deleted = redis().del(keys.toArray(String[]::new));
            return deleted != null && deleted > 0;
        }
        return false;
    }

    /** Frees the user's seat without auto-promoting anyone from the hand-raise queue. */
    public boolean releaseSeatOnly(UUID roomId, UUID userId) {
        String id = userId.toString();
        boolean removed = redis().zrem(stageKey(roomId), id) > 0;
        redis().hdel(seatModesKey(roomId), id);
        return removed;
    }

    /** Frees the user's seat and, atomically, seats the longest-waiting hand-raiser; returns who was seated. */
    public Optional<UUID> releaseAndPromoteNext(UUID roomId, UUID userId) {
        return releaseAndPromoteQueued(roomId, userId).map(PromotedFromQueue::userId);
    }

    /**
     * As {@link #releaseAndPromoteNext} but also returns the promoted user's
     * requested mode, so a MICRO_MIC head can be given the soft-expiry seat
     * pass. NOTE: no current caller auto-promotes on seat release (leave /
     * demote / vacate deliberately only free the seat; a moderator promotes),
     * so this stays available rather than wired into those paths.
     */
    public Optional<PromotedFromQueue> releaseAndPromoteQueued(UUID roomId, UUID userId) {
        List<?> result = queueReleaseAndPromoteScript.execute(redis(), ScriptOutputType.MULTI,
                new String[]{stageKey(roomId), queueKey(roomId), queueMetaKey(roomId), seatModesKey(roomId)},
                userId.toString(), nowMillis(), ttlSeconds);
        if (result == null || result.isEmpty() || result.getFirst() == null) {
            return Optional.empty();
        }
        UUID promoted = UUID.fromString((String) result.getFirst());
        SeatMode mode = SeatMode.STANDARD;
        if (result.size() > 1 && result.get(1) instanceof String raw && !raw.isBlank()) {
            try { mode = SeatMode.valueOf(raw); } catch (IllegalArgumentException ignored) { }
        }
        return Optional.of(new PromotedFromQueue(promoted, mode));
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
        RedisFuture<Map<String, String>> queueMeta = redis.hgetall(queueMetaKey(roomId));
        RedisFuture<Set<String>> mods = redis.smembers(moderatorsKey(roomId));
        RedisFuture<Set<String>> muted = redis.smembers(micMuteKey(roomId));
        RedisFuture<List<ScoredValue<String>>> invites = redis.zrangebyscoreWithScores(
                invitesKey(roomId),
                Range.create((double) clock.millis(), Double.POSITIVE_INFINITY));
        await(speakers, queue, queueMeta, mods, muted, invites);
        List<UUID> speakerIds = speakers.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> queueIds = queue.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> modIds = mods.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<UUID> hostMutedIds = muted.toCompletableFuture().join().stream().map(UUID::fromString).toList();
        List<ScoredValue<String>> activeInvites = invites.toCompletableFuture().join();
        List<StageInviteInfo> inviteDetails = loadInviteDetails(redis, roomId, activeInvites);
        List<UUID> inviteIds = inviteDetails.stream().map(StageInviteInfo::userId).toList();
        // Shared broadcast payload: intent only where the queued user opted
        // in. Self/moderators get full intent from GET stage / join snapshot.
        List<QueueEntryResponse> queueView = queueEntries(
                queue.toCompletableFuture().join(), queueMeta.toCompletableFuture().join()).stream()
                .map(entry -> QueueEntryResponse.from(entry, null, false))
                .toList();
        return new StageState(speakerIds, queueIds, modIds, hostMutedIds, inviteIds, inviteDetails, queueView);
    }

    public static List<StageInviteInfo> loadInviteDetails(RedisAsyncCommands<String, String> redis,
                                                   UUID roomId,
                                                   List<ScoredValue<String>> activeInvites) {
        if (activeInvites.isEmpty()) {
            return List.of();
        }
        String[] metaKeys = activeInvites.stream()
                .map(sv -> inviteKey(roomId, UUID.fromString(sv.getValue())))
                .toArray(String[]::new);
        List<KeyValue<String, String>> metaValues = redis.mget(metaKeys).toCompletableFuture().join();
        List<StageInviteInfo> details = new ArrayList<>(activeInvites.size());
        for (int i = 0; i < activeInvites.size(); i++) {
            ScoredValue<String> sv = activeInvites.get(i);
            UUID targetUserId = UUID.fromString(sv.getValue());
            long expiresAtMillis = (long) sv.getScore();
            String rawMeta = i < metaValues.size() && metaValues.get(i).hasValue()
                    ? metaValues.get(i).getValue()
                    : null;
            details.add(parseInviteMeta(roomId, targetUserId, expiresAtMillis, rawMeta));
        }
        return details;
    }

    private static StageInviteInfo parseInviteMeta(UUID roomId,
                                                   UUID targetUserId,
                                                   long expiresAtMillis,
                                                   @Nullable String rawMeta) {
        UUID inviteId = null;
        UUID inviterId = null;
        if (rawMeta != null && !rawMeta.isBlank()) {
            int sep = rawMeta.indexOf('|');
            if (sep > 0) {
                inviteId = parseUuidOrNull(rawMeta.substring(0, sep));
                inviterId = parseUuidOrNull(rawMeta.substring(sep + 1));
            } else {
                inviterId = parseUuidOrNull(rawMeta);
            }
        }
        if (inviteId == null) {
            inviteId = UUID.nameUUIDFromBytes((roomId + ":" + targetUserId + ":" + expiresAtMillis)
                    .getBytes(StandardCharsets.UTF_8));
        }
        return new StageInviteInfo(inviteId, targetUserId, inviterId, Instant.ofEpochMilli(expiresAtMillis));
    }

    private static @Nullable UUID parseUuidOrNull(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static String micMuteKey(UUID roomId) {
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
        keys.add(queueMetaKey(roomId));
        keys.add(invitesKey(roomId));
        keys.add(micMuteKey(roomId));
        keys.add(selfMuteKey(roomId));
        keys.add(seatModesKey(roomId));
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

    public static String seatModesKey(UUID roomId) {
        return roomKey(roomId, "seat-modes");
    }

    public static String moderatorsKey(UUID roomId) {
        return roomKey(roomId, "moderators");
    }

    public static String selfMuteKey(UUID roomId) {
        return roomKey(roomId, "selfmute");
    }

    private RedisCommands<String, String> redis() {
        return connection.sync();
    }

    private String nowMillis() {
        return Long.toString(clock.millis());
    }

    public static String stageKey(UUID roomId) {
        return roomKey(roomId, "stage");
    }

    public static String queueKey(UUID roomId) {
        return roomKey(roomId, "hand-queue");
    }

    public static String queueMetaKey(UUID roomId) {
        return roomKey(roomId, "hand-queue:meta");
    }

    public static String invitesKey(UUID roomId) {
        return roomKey(roomId, "stage-invites");
    }

    public static String inviteKey(UUID roomId, UUID userId) {
        return roomKey(roomId, "stage-invite:" + userId);
    }
}
