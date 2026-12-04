package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.chat.domain.Reaction;
import com.sadafm.livecommunication.chat.domain.ReactionBurst;
import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.domain.ParticipantProfileUpdate;
import com.sadafm.livecommunication.presence.domain.PresenceChange;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomRealtimeEvent;
import com.sadafm.livecommunication.room.domain.RoomSettings;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Singleton
@Slf4j
@RequiredArgsConstructor
public class RoomEvents {

    private static final int MAX_REACTIONS_PER_MESSAGE = 24;
    private static final int MAX_AVATAR_URL_LENGTH = 256;

    private static final class Pending {
        final Set<UUID> joined = new LinkedHashSet<>();
        final Set<UUID> left = new LinkedHashSet<>();

        Pending followedBy(Pending newer) {
            joined.removeAll(newer.left);
            left.removeAll(newer.joined);
            joined.addAll(newer.joined);
            left.addAll(newer.left);
            return this;
        }
    }

    private final LiveKitGateway gateway;
    private final StageRepository stage;
    private final LiveStatsRepository liveStats;
    private final Clock clock;
    private final RoomFeed feed;

    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<UUID, List<ReactionBurst>> reactions = new ConcurrentHashMap<>();
    private final Map<UUID, com.sadafm.livecommunication.room.domain.Engagement.Update> pendingPolls = new ConcurrentHashMap<>();

    public static Map<String, String> buildParticipantAttributes(
            RoomAuthority authority,
            String position,
            @Nullable String displayName,
            @Nullable String avatarUrl,
            @Nullable Long seatJoinedAtMillis) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("authority", authority.name());
        attrs.put("position", position);
        if (displayName != null && !displayName.isBlank()) {
            attrs.put("displayName", displayName);
        }
        String safeAvatarUrl = sanitizeAvatarUrl(avatarUrl);
        if (safeAvatarUrl != null) {
            attrs.put("avatarUrl", safeAvatarUrl);
        }
        if (seatJoinedAtMillis != null) {
            attrs.put("seatJoinedAt", Long.toString(seatJoinedAtMillis));
        }
        return Map.copyOf(attrs);
    }

    @Nullable
    private static String sanitizeAvatarUrl(@Nullable String avatarUrl) {
        if (avatarUrl == null) {
            return null;
        }
        String trimmed = avatarUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_AVATAR_URL_LENGTH) {
            return null;
        }
        try {
            String scheme = URI.create(trimmed).getScheme();
            return ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) ? trimmed : null;
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    public void announce(UUID roomId, RoomEventType type, @Nullable UUID targetUserId) {
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(type, roomId, targetUserId, clock.instant(),
                null, null, null, null, null, null, null));
    }

    public void announceTargeted(UUID roomId, RoomEventType type, UUID targetUserId) {
        gateway.sendTargetedRoomEvent(roomId, targetUserId, new RoomRealtimeEvent(type, roomId, targetUserId, clock.instant(),
                null, null, null, null, null, null, null));
    }

    public void announceWithExpiry(UUID roomId, RoomEventType type, @Nullable UUID targetUserId, Instant expiresAt) {
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(type, roomId, targetUserId, clock.instant(),
                null, null, null, null, null, null, expiresAt));
    }

    public void announceEngagement(UUID roomId, RoomEventType type, com.sadafm.livecommunication.room.domain.Engagement.Update update) {
        if (type == RoomEventType.POLL_UPDATED) {
            pendingPolls.put(roomId, update);
            return;
        }
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(type, roomId, null, clock.instant(),
                null, null, null, null, null, null, null, update));
    }

    public void announceTargetedEngagement(UUID roomId, UUID targetUserId, RoomEventType type,
                                           com.sadafm.livecommunication.room.domain.Engagement.Update update) {
        gateway.sendTargetedRoomEvent(roomId, targetUserId, new RoomRealtimeEvent(type, roomId, targetUserId,
                clock.instant(), null, null, null, null, null, null, null, update));
    }

    public void announceStage(UUID roomId, RoomEventType type, @Nullable UUID targetUserId) {
        var at = clock.instant();
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(type, roomId, targetUserId, at,
                stage.snapshot(roomId), null, null, null, null, null, null));
        pending.computeIfAbsent(roomId, id -> new Pending());
    }

    public void announceSettings(UUID roomId, RoomSettings settings) {
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.ROOM_UPDATED, roomId, null, clock.instant(),
                null, null, null, settings, null, null, null));
    }

    public void announceParticipantProfileUpdate(UUID roomId, UUID userId, String avatarUrl) {
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.PARTICIPANT_PROFILE_UPDATED, roomId, userId, clock.instant(),
                null, null, null, null, new ParticipantProfileUpdate(userId, avatarUrl), null, null));
    }

    void announceCommentPinned(UUID roomId, String commentId) {
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.COMMENT_PINNED, roomId, null, clock.instant(),
                null, null, null, null, null, commentId, null));
    }

    void announceCommentUnpinned(UUID roomId, String commentId) {
        gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.COMMENT_UNPINNED, roomId, null, clock.instant(),
                null, null, null, null, null, commentId, null));
    }

    public void userJoined(UUID roomId, UUID userId) {
        pending.compute(roomId, (id, changes) -> {
            Pending next = changes == null ? new Pending() : changes;
            next.left.remove(userId);
            next.joined.add(userId);
            return next;
        });
    }

    public void userLeft(UUID roomId, UUID userId) {
        pending.compute(roomId, (id, changes) -> {
            Pending next = changes == null ? new Pending() : changes;
            next.joined.remove(userId);
            next.left.add(userId);
            return next;
        });
    }

    @Scheduled(fixedDelay = "${voice-room.presence-batch:2s}")
    void sendPresenceChanges() {
        Map<UUID, Pending> changed = new LinkedHashMap<>();
        for (UUID roomId : List.copyOf(pending.keySet())) {
            Pending changes = pending.remove(roomId);
            if (changes != null) {
                changed.put(roomId, changes);
            }
        }
        if (changed.isEmpty()) {
            return;
        }
        Map<UUID, LiveStatsRepository.AudienceStats> stats;
        try {
            stats = liveStats.findWithAudience(changed.keySet());
        } catch (RuntimeException e) {
            changed.forEach((roomId, older) -> pending.merge(roomId, older, (newer, previous) -> previous.followedBy(newer)));
            log.warn("Could not read presence changes for {} rooms; retrying in the next batch", changed.size(), e);
            return;
        }
        changed.forEach((roomId, changes) -> {
            var live = stats.get(roomId);
            feed.stats(roomId, live.room());
            try {
                gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.PRESENCE_CHANGED, roomId, null, clock.instant(), null,
                        new PresenceChange(live.room().participantCount(), live.audienceCount(),
                                new ArrayList<>(changes.joined), new ArrayList<>(changes.left)),
                        null, null, null, null, null));
            } catch (RuntimeException e) {
                log.warn("Could not announce who came and went in room {}", roomId, e);
            }
        });
    }

    public void reacted(UUID roomId, UUID userId, Reaction reaction) {
        reactions.compute(roomId, (id, bursts) -> {
            List<ReactionBurst> next = bursts == null ? new ArrayList<>() : bursts;
            if (next.size() < MAX_REACTIONS_PER_MESSAGE) {
                next.add(new ReactionBurst(userId, reaction));
            }
            return next;
        });
    }

    @Scheduled(fixedDelay = "1s")
    void sendPollUpdates() {
        for (UUID roomId : List.copyOf(pendingPolls.keySet())) {
            var update = pendingPolls.remove(roomId);
            if (update != null) {
                gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.POLL_UPDATED, roomId, null,
                        clock.instant(), null, null, null, null, null, null, null, update));
            }
        }
    }

    @Scheduled(fixedDelay = "${voice-room.reaction-batch:300ms}")
    void sendReactions() {
        for (UUID roomId : List.copyOf(reactions.keySet())) {
            List<ReactionBurst> bursts = reactions.remove(roomId);
            if (bursts == null || bursts.isEmpty()) {
                continue;
            }
            try {
                gateway.broadcastRoomEvent(new RoomRealtimeEvent(RoomEventType.REACTIONS, roomId, null, clock.instant(),
                        null, null, bursts, null, null, null, null));
            } catch (RuntimeException e) {
                log.warn("Could not announce reactions in room {}", roomId, e);
            }
        }
    }
}
