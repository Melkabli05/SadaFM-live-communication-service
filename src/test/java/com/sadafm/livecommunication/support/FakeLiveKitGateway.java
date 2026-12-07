package com.sadafm.livecommunication.support;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomRealtimeEvent;
import io.micronaut.context.annotation.Replaces;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Stands in for LiveKit in tests: records what the application asked the media server to do. */
@Singleton
@Replaces(LiveKitGateway.class)
public class FakeLiveKitGateway implements LiveKitGateway {

    public record PermissionChange(UUID roomId, UUID userId, boolean canPublish) {
    }

    public record SubscriptionChange(UUID roomId, UUID userId, List<String> trackSids, boolean subscribe) {
    }

    public record Removal(UUID roomId, UUID userId) {
    }

    public record AttributeUpdate(UUID roomId, UUID userId, java.util.Map<String, String> attributes) {
    }

    /** When set, {@link #createRoom} fails with it, to test what happens if the media server is down. */
    public volatile RuntimeException createRoomFailure;
    public volatile RuntimeException updateParticipantAttributesFailure;
    public volatile RuntimeException updateParticipantStateFailure;

    /** While set, deleting a room waits for it to be counted down: a media server that is slow to answer. */
    public volatile java.util.concurrent.CountDownLatch deleteRoomGate;

    public final List<RoomRealtimeEvent> events = new CopyOnWriteArrayList<>();
    public final List<RoomRealtimeEvent> targetedEvents = new CopyOnWriteArrayList<>();
    public final List<RoomRealtimeEvent> presenceEvents = new CopyOnWriteArrayList<>();
    public final List<com.sadafm.livecommunication.chat.domain.ChatEvent> chatEvents = new CopyOnWriteArrayList<>();
    public final List<UUID> createdRooms = new CopyOnWriteArrayList<>();
    public final List<UUID> closedRooms = new CopyOnWriteArrayList<>();
    public final List<PermissionChange> permissionChanges = new CopyOnWriteArrayList<>();
    public final List<SubscriptionChange> subscriptionChanges = new CopyOnWriteArrayList<>();
    public final List<Removal> mutes = new CopyOnWriteArrayList<>();
    public final List<Removal> removals = new CopyOnWriteArrayList<>();
    public final List<AttributeUpdate> attributeUpdates = new CopyOnWriteArrayList<>();
    public final Set<Removal> connectedParticipants = ConcurrentHashMap.newKeySet();
    public final AtomicInteger participantConnectionChecks = new AtomicInteger();

    public void reset() {
        createRoomFailure = null;
        updateParticipantAttributesFailure = null;
        updateParticipantStateFailure = null;
        events.clear();
        targetedEvents.clear();
        deleteRoomGate = null;
        presenceEvents.clear();
        chatEvents.clear();
        createdRooms.clear();
        closedRooms.clear();
        permissionChanges.clear();
        subscriptionChanges.clear();
        removals.clear();
        attributeUpdates.clear();
        mutes.clear();
        connectedParticipants.clear();
        participantConnectionChecks.set(0);
    }

    @Override
    public void createRoom(UUID roomId) {
        if (createRoomFailure != null) {
            throw createRoomFailure;
        }
        createdRooms.add(roomId);
    }

    @Override
    public void deleteRoom(UUID roomId) {
        java.util.concurrent.CountDownLatch gate = deleteRoomGate;
        if (gate != null) {
            try {
                gate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        closedRooms.add(roomId);
    }

    @Override
    public boolean isParticipantConnected(UUID roomId, UUID userId) {
        participantConnectionChecks.incrementAndGet();
        return connectedParticipants.contains(new Removal(roomId, userId));
    }

    @Override
    public Set<UUID> listParticipantIds(UUID roomId) {
        return connectedParticipants.stream()
                .filter(entry -> entry.roomId().equals(roomId))
                .map(Removal::userId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public static final String SERVER_URL = "wss://livekit.test";

    @Override
    public String serverUrl() {
        return SERVER_URL;
    }

    @Override
    public String generateToken(UUID roomId, UUID userId, boolean canPublish) {
        return "token:" + userId + ":publish=" + canPublish;
    }

    @Override
    public void setPublishPermission(UUID roomId, UUID userId, boolean canPublish) {
        permissionChanges.add(new PermissionChange(roomId, userId, canPublish));
    }

    @Override
    public void updateParticipantState(UUID roomId, UUID userId, Boolean canPublish, Map<String, String> attributes) {
        if (updateParticipantStateFailure != null) {
            throw updateParticipantStateFailure;
        }
        if (canPublish != null) {
            setPublishPermission(roomId, userId, canPublish);
        }
        attributeUpdates.add(new AttributeUpdate(roomId, userId, Map.copyOf(attributes)));
    }

    @Override
    public void updateParticipantAttributes(UUID roomId, UUID userId, Map<String, String> attributes) {
        if (updateParticipantAttributesFailure != null) {
            throw updateParticipantAttributesFailure;
        }
        attributeUpdates.add(new AttributeUpdate(roomId, userId, Map.copyOf(attributes)));
    }

    /** Like the real gateway, an empty list is a no-op. */
    @Override
    public void updateSubscriptions(UUID roomId, UUID userId, List<String> trackSids, boolean subscribe) {
        if (!trackSids.isEmpty()) {
            subscriptionChanges.add(new SubscriptionChange(roomId, userId, List.copyOf(trackSids), subscribe));
        }
    }

    @Override
    public void muteMicrophone(UUID roomId, UUID userId) {
        mutes.add(new Removal(roomId, userId));
    }

    @Override
    public void removeParticipant(UUID roomId, UUID userId) {
        connectedParticipants.remove(new Removal(roomId, userId));
        removals.add(new Removal(roomId, userId));
    }

    @Override
    public void broadcastChatEvent(com.sadafm.livecommunication.chat.domain.ChatEvent event) {
        chatEvents.add(event);
    }

    @Override
    public void broadcastRoomEvent(RoomRealtimeEvent event) {
        (event.type() == RoomEventType.PRESENCE_CHANGED ? presenceEvents : events).add(event);
    }

    @Override
    public void sendTargetedRoomEvent(UUID roomId, UUID targetUserId, RoomRealtimeEvent event) {
        targetedEvents.add(event);
    }
}
