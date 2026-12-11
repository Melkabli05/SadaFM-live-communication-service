package com.sadafm.livecommunication.chat.repository;

import com.sadafm.livecommunication.chat.domain.ChatState;
import com.sadafm.livecommunication.chat.domain.CommentReactions;
import com.sadafm.livecommunication.chat.domain.CommentType;
import com.sadafm.livecommunication.chat.domain.CorrectionStatus;
import com.sadafm.livecommunication.chat.domain.Reaction;
import com.sadafm.livecommunication.chat.domain.RoomComment;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.shared.config.VoiceRoomProperties;
import com.sadafm.livecommunication.shared.redis.LuaScript;
import com.sadafm.livecommunication.shared.redis.RedisRepository;
import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.io.ResourceResolver;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A room's chat, kept in Redis and nowhere else: chat is gone with the room, so it costs the database nothing.
 * <ul>
 *   <li>{@code voiceroom:{id}:comments} - LIST of comments as JSON, newest first, cut to the last {@link #KEPT}</li>
 *   <li>{@code voiceroom:{id}:topic} - the pinned topic</li>
 *   <li>{@code voiceroom:{id}:chat-muted} - SET of the people the host muted</li>
 *   <li>{@code voiceroom:{id}:chat-rate:{userId}} - how many comments a person made in the current window</li>
 *   <li>{@code voiceroom:{id}:reaction-counts} - HASH of {@code commentId|REACTION} to how many people chose it</li>
 *   <li>{@code voiceroom:{id}:reactions-by:{userId}} - HASH of comment to the reaction this person chose (it is what they are told is theirs)</li>
 * </ul>
 */
@Singleton
@Slf4j
public class CommentRepository extends RedisRepository {

    /** What posting came to. */
    public enum Posting {
        KEPT, NOT_IN_ROOM, MUTED, TOO_FAST
    }

    /** What reacting came to: {@code previous} is what the person reacted with before, when it changed. */
    public record Reacted(Outcome outcome, @Nullable Reaction previous) {
        public enum Outcome {
            CHANGED, UNCHANGED, NOT_IN_ROOM, MUTED, NO_SUCH_COMMENT
        }
    }

    /** What answering a correction came to. {@code ALREADY_RESOLVED} carries the status it already had, so a repeat of the same answer is a no-op. */
    public record Resolved(Outcome outcome, @Nullable CorrectionStatus status) {
        public enum Outcome {
            RESOLVED, NO_SUCH_COMMENT, NOT_A_CORRECTION, NOT_CORRECTED_AUTHOR, ALREADY_RESOLVED
        }
    }

    public static final int KEPT = 50;

    private final PresenceRepository presence;
    private final Clock clock;
    private final ObjectMapper json;
    private final LuaScript postScript;
    private final LuaScript reactScript;
    private final long ttlSeconds;
    private final int perWindow;
    private final long windowSeconds;

    public CommentRepository(StatefulRedisConnection<String, String> connection, PresenceRepository presence, Clock clock,
                             ObjectMapper json, ResourceResolver resources, VoiceRoomProperties properties) {
        super(connection);
        this.presence = presence;
        this.clock = clock;
        this.json = json;
        this.postScript = LuaScript.load(resources, "lua/post_comment.lua");
        this.reactScript = LuaScript.load(resources, "lua/react_comment.lua");
        this.ttlSeconds = properties.stateTtl().toSeconds();
        this.perWindow = properties.commentsPerWindow();
        this.windowSeconds = Math.max(1, properties.commentWindow().toSeconds());
    }

    /**
     * Keeps the comment unless the person is not in the room, is muted or has used their share of the window: one round trip, decided
     * atomically, so a comment costs Redis a single script call however many rules it passes.
     */
    public Posting post(UUID roomId, UUID userId, RoomComment comment) {
        Long result = postScript.execute(connection.sync(), ScriptOutputType.INTEGER,
                new String[]{mutedKey(roomId), rateKey(roomId, userId), commentsKey(roomId), PresenceRepository.key(roomId)},
                userId.toString(), write(comment), Integer.toString(perWindow), Long.toString(windowSeconds),
                Integer.toString(KEPT), Long.toString(ttlSeconds), Long.toString(presence.freshnessCutoff().toEpochMilli()));
        return switch (Math.toIntExact(result)) {
            case -3 -> Posting.NOT_IN_ROOM;
            case -1 -> Posting.MUTED;
            case -2 -> Posting.TOO_FAST;
            case 1 -> Posting.KEPT;
            default -> throw new IllegalStateException("Unexpected comment posting outcome: " + result);
        };
    }

    /**
     * Sets, changes or (with no reaction) takes back the person's reaction to a comment, again in one script call: in the room, not muted and
     * the comment still there, or nothing changes.
     */
    public Reacted react(UUID roomId, UUID userId, UUID commentId, @Nullable Reaction reaction) {
        List<Object> result = reactScript.execute(connection.sync(), ScriptOutputType.MULTI,
                new String[]{PresenceRepository.key(roomId), mutedKey(roomId), commentsKey(roomId), reactionCountsKey(roomId), reactionsByKey(roomId, userId)},
                userId.toString(), commentId.toString(), reaction == null ? "" : reaction.name(), Long.toString(ttlSeconds),
                Long.toString(presence.freshnessCutoff().toEpochMilli()));
        long outcome = integerField(result, 0);
        return switch (Math.toIntExact(outcome)) {
            case -3 -> new Reacted(Reacted.Outcome.NOT_IN_ROOM, null);
            case -1 -> new Reacted(Reacted.Outcome.MUTED, null);
            case -4 -> new Reacted(Reacted.Outcome.NO_SUCH_COMMENT, null);
            case 0 -> new Reacted(Reacted.Outcome.UNCHANGED, null);
            case 1 -> new Reacted(Reacted.Outcome.CHANGED, reactionOf(stringField(result, 1)));
            default -> throw new IllegalStateException("Unexpected comment reaction outcome: " + outcome);
        };
    }

    /**
     * What a person in the room sees on opening the chat: comments (oldest first), the topic and whether they are muted, in one round trip,
     * with the check that they are in the room travelling in it. The host also gets everyone muted, one more command in the same trip.
     * Empty for someone who is not in the room.
     */
    public Optional<ChatState> state(UUID roomId, UUID userId, boolean host) {
        RedisAsyncCommands<String, String> redis = connection.async();
        RedisFuture<Double> joined = redis.zscore(PresenceRepository.key(roomId), userId.toString());
        PendingChat pending = requestChat(redis, roomId, userId);
        RedisFuture<Set<String>> everyoneMuted = host ? redis.smembers(mutedKey(roomId)) : null;
        await(joined);
        Double lastSeen = joined.toCompletableFuture().join();
        if (lastSeen == null || lastSeen < presence.freshnessCutoff().toEpochMilli()) {
            return Optional.empty();
        }
        List<UUID> mutedUsers = host ? everyoneMuted.toCompletableFuture().join().stream().map(UUID::fromString).toList() : List.of();
        return Optional.of(readChat(roomId, pending, mutedUsers));
    }

    record PendingChat(RedisFuture<List<String>> comments, RedisFuture<String> topic, RedisFuture<Boolean> muted,
                       RedisFuture<Map<String, String>> counts, RedisFuture<Map<String, String>> mine) {
    }

    private static PendingChat requestChat(RedisAsyncCommands<String, String> redis, UUID roomId, UUID userId) {
        RedisFuture<List<String>> comments = redis.lrange(commentsKey(roomId), 0, KEPT - 1);
        RedisFuture<String> topic = redis.get(topicKey(roomId));
        RedisFuture<Boolean> muted = redis.sismember(mutedKey(roomId), userId.toString());
        RedisFuture<Map<String, String>> counts = redis.hgetall(reactionCountsKey(roomId));
        RedisFuture<Map<String, String>> mine = redis.hgetall(reactionsByKey(roomId, userId));
        return new PendingChat(comments, topic, muted, counts, mine);
    }

    private ChatState readChat(UUID roomId, PendingChat pending, List<UUID> mutedUsers) {
        await(pending.comments(), pending.topic(), pending.muted());
        List<RoomComment> oldestFirst = readHistory(roomId, pending.comments().toCompletableFuture().join());
        var reactions = reactionsTo(oldestFirst, pending.counts().toCompletableFuture().join(), pending.mine().toCompletableFuture().join());
        return new ChatState(oldestFirst, pending.topic().toCompletableFuture().join(), pending.muted().toCompletableFuture().join(),
                mutedUsers, reactions);
    }

    public List<RoomComment> readHistory(UUID roomId, List<String> newestFirst) {
        List<RoomComment> oldestFirst = new ArrayList<>();
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            read(roomId, newestFirst.get(i)).ifPresent(oldestFirst::add);
        }
        return oldestFirst;
    }

    record PendingReactions(RedisFuture<List<KeyValue<String, String>>> counts, RedisFuture<List<KeyValue<String, String>>> mine) {
    }

    public static PendingReactions requestReactions(RedisAsyncCommands<String, String> redis, UUID roomId, UUID userId,
                                             List<RoomComment> comments) {
        String[] ids = comments.stream().map(comment -> comment.id().toString()).toArray(String[]::new);
        String[] counts = Arrays.stream(ids).flatMap(id -> Arrays.stream(Reaction.values()).map(reaction -> id + "|" + reaction))
                .toArray(String[]::new);
        return new PendingReactions(redis.hmget(reactionCountsKey(roomId), counts), redis.hmget(reactionsByKey(roomId, userId), ids));
    }

    public static List<CommentReactions> readReactions(List<RoomComment> comments, PendingReactions pending) {
        return pending == null ? List.of() : reactionsTo(comments, values(pending.counts()), values(pending.mine()));
    }

    private static Map<String, String> values(RedisFuture<List<KeyValue<String, String>>> pending) {
        Map<String, String> values = new HashMap<>();
        pending.toCompletableFuture().join().forEach(value -> {
            if (value.hasValue()) values.put(value.getKey(), value.getValue());
        });
        return values;
    }

    /** What each of these comments was reacted to with, as this person sees it. Comments nobody reacted to have no entry. */
    private static List<CommentReactions> reactionsTo(List<RoomComment> shown, Map<String, String> counts, Map<String, String> mine) {
        Map<UUID, Map<Reaction, Integer>> byComment = new HashMap<>();
        counts.forEach((field, people) -> {
            int split = field.indexOf('|');
            Reaction reaction = split < 0 ? null : reactionOf(field.substring(split + 1));
            if (reaction != null) {
                byComment.computeIfAbsent(UUID.fromString(field.substring(0, split)), id -> new EnumMap<>(Reaction.class))
                        .put(reaction, Integer.parseInt(people));
            }
        });
        return shown.stream()
                .filter(comment -> byComment.containsKey(comment.id()))
                .map(comment -> new CommentReactions(comment.id(), byComment.get(comment.id()), reactionOf(mine.get(comment.id().toString()))))
                .toList();
    }

    /** Returns the author of the given comment if it still exists in the room's chat. */
    public Optional<UUID> authorOf(UUID roomId, UUID commentId) {
        for (String raw : connection.sync().lrange(commentsKey(roomId), 0, -1)) {
            Optional<RoomComment> parsed = read(roomId, raw);
            if (parsed.isPresent() && parsed.get().id().equals(commentId)) {
                return Optional.of(parsed.get().authorId());
            }
        }
        return Optional.empty();
    }

    /** Removes the comment; false if there was none with that id. Matched by its id, not by text that may appear in a reply to it. */
    public boolean delete(UUID roomId, UUID commentId) {
        for (String raw : connection.sync().lrange(commentsKey(roomId), 0, -1)) {
            if (read(roomId, raw).filter(comment -> comment.id().equals(commentId)).isPresent()) {
                connection.sync().hdel(reactionCountsKey(roomId), Arrays.stream(Reaction.values()).map(reaction -> commentId + "|" + reaction).toArray(String[]::new));
                return connection.sync().lrem(commentsKey(roomId), 1, raw) > 0;
            }
        }
        return false;
    }

    public void mute(UUID roomId, UUID userId) {
        RedisAsyncCommands<String, String> redis = connection.async();
        await(redis.sadd(mutedKey(roomId), userId.toString()), redis.expire(mutedKey(roomId), ttlSeconds));
    }

    public void unmute(UUID roomId, UUID userId) {
        connection.sync().srem(mutedKey(roomId), userId.toString());
    }

    public void pinTopic(UUID roomId, String topic) {
        connection.sync().setex(topicKey(roomId), ttlSeconds, topic);
    }

    public void clearTopic(UUID roomId) {
        connection.sync().del(topicKey(roomId));
    }

    public boolean pinComment(UUID roomId, UUID commentId) {
        List<String> allComments = connection.sync().lrange(commentsKey(roomId), 0, -1);
        for (String raw : allComments) {
            Optional<RoomComment> maybe = read(roomId, raw);
            if (maybe.isPresent() && maybe.get().id().equals(commentId)) {
                String newRaw = write(maybe.get().withPinnedAt(clock.instant()));
                return connection.sync().lset(commentsKey(roomId), allComments.indexOf(raw), newRaw) != null;
            }
        }
        return false;
    }

    public boolean unpinComment(UUID roomId, UUID commentId) {
        List<String> allComments = connection.sync().lrange(commentsKey(roomId), 0, -1);
        for (String raw : allComments) {
            Optional<RoomComment> maybe = read(roomId, raw);
            if (maybe.isPresent() && maybe.get().id().equals(commentId)) {
                String newRaw = write(maybe.get().withPinnedAt(null));
                return connection.sync().lset(commentsKey(roomId), allComments.indexOf(raw), newRaw) != null;
            }
        }
        return false;
    }

    /** One comment by id, if it is still in the kept history. */
    public Optional<RoomComment> find(UUID roomId, UUID commentId) {
        for (String raw : connection.sync().lrange(commentsKey(roomId), 0, -1)) {
            Optional<RoomComment> parsed = read(roomId, raw);
            if (parsed.isPresent() && parsed.get().id().equals(commentId)) {
                return parsed;
            }
        }
        return Optional.empty();
    }

    /**
     * Records the corrected person's answer on a correction, in place in the history list (the same read-modify-write the pin uses; the
     * list is capped at {@link #KEPT}, so the scan stays short). Only the author of the corrected message may answer: that author was
     * captured on the correction when it was posted, with the {@code replyTo} comment's author as the fallback for older corrections.
     * Answering twice with the same status is a no-op; answering the other way once resolved is refused.
     */
    public Resolved resolveCorrection(UUID roomId, UUID userId, UUID commentId, CorrectionStatus status) {
        List<String> allComments = connection.sync().lrange(commentsKey(roomId), 0, -1);
        RoomComment correction = null;
        String correctionRaw = null;
        UUID replyToAuthorId = null;
        for (String raw : allComments) {
            Optional<RoomComment> maybe = read(roomId, raw);
            if (maybe.isEmpty()) {
                continue;
            }
            if (maybe.get().id().equals(commentId)) {
                correction = maybe.get();
                correctionRaw = raw;
            }
        }
        if (correction == null) {
            return new Resolved(Resolved.Outcome.NO_SUCH_COMMENT, null);
        }
        if (correction.type() != CommentType.CORRECTION) {
            return new Resolved(Resolved.Outcome.NOT_A_CORRECTION, null);
        }
        UUID correctedAuthorId = correction.correctionForAuthorId();
        if (correctedAuthorId == null && correction.replyTo() != null) {
            for (String raw : allComments) {
                Optional<RoomComment> maybe = read(roomId, raw);
                if (maybe.isPresent() && maybe.get().id().equals(correction.replyTo())) {
                    replyToAuthorId = maybe.get().authorId();
                    break;
                }
            }
            correctedAuthorId = replyToAuthorId;
        }
        if (correctedAuthorId == null || !correctedAuthorId.equals(userId)) {
            return new Resolved(Resolved.Outcome.NOT_CORRECTED_AUTHOR, null);
        }
        CorrectionStatus current = correction.correctionStatus() == null
                ? CorrectionStatus.PENDING : correction.correctionStatus();
        if (current != CorrectionStatus.PENDING) {
            return new Resolved(Resolved.Outcome.ALREADY_RESOLVED, current);
        }
        String newRaw = write(correction.withCorrectionStatus(status));
        connection.sync().lset(commentsKey(roomId), allComments.indexOf(correctionRaw), newRaw);
        return new Resolved(Resolved.Outcome.RESOLVED, status);
    }

    /** The chat of a room that has closed. (The per-person counters and what each person reacted with expire on their own.) */
    public void clear(UUID roomId) {
        connection.sync().del(commentsKey(roomId), topicKey(roomId), mutedKey(roomId), reactionCountsKey(roomId));
    }

    private String write(RoomComment comment) {
        try {
            return json.writeValueAsString(comment);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Optional<RoomComment> read(UUID roomId, String raw) {
        try {
            return Optional.of(json.readValue(raw, RoomComment.class));
        } catch (IOException e) {
            log.warn("Skipping a comment in room {} that could not be read ({})", roomId, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public static String commentsKey(UUID roomId) {
        return roomKey(roomId, "comments");
    }

    public static String topicKey(UUID roomId) {
        return roomKey(roomId, "topic");
    }

    public static String mutedKey(UUID roomId) {
        return roomKey(roomId, "chat-muted");
    }

    private static String reactionCountsKey(UUID roomId) {
        return roomKey(roomId, "reaction-counts");
    }

    private static String reactionsByKey(UUID roomId, UUID userId) {
        return roomKey(roomId, "reactions-by:" + userId);
    }

    /** The reaction a stored name stands for; none for an empty or unknown one (a name this version no longer has). */
    private static @Nullable Reaction reactionOf(@Nullable String name) {
        try {
            return name == null || name.isEmpty() ? null : Reaction.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static long integerField(List<?> result, int index) {
        if (result.size() <= index || !(result.get(index) instanceof Long value)) {
            throw new IllegalStateException("Redis returned incomplete comment reaction data");
        }
        return value;
    }

    private static String stringField(List<?> result, int index) {
        if (result.size() <= index || !(result.get(index) instanceof String value)) {
            throw new IllegalStateException("Redis returned incomplete comment reaction data");
        }
        return value;
    }

    private static String rateKey(UUID roomId, UUID userId) {
        return roomKey(roomId, "chat-rate:" + userId);
    }
}
