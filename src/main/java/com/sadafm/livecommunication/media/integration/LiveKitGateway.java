package com.sadafm.livecommunication.media.integration;

import com.sadafm.livecommunication.chat.domain.ChatEvent;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.room.domain.RoomRealtimeEvent;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.core.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Outbound media server boundary (LiveKit): rooms, signed join tokens, permissions, subscriptions and moderation.
 * A LiveKit room is addressed by the voice room id.
 */
public interface LiveKitGateway {

    void createRoom(@NonNull UUID roomId);

    /** Disconnects everyone and discards the media room. Idempotent. */
    void deleteRoom(@NonNull UUID roomId);

    /** Returns the UUIDs of rooms currently open on LiveKit. */
    default Set<UUID> listActiveRoomIds() {
        return Set.of();
    }

    /** Returns the UUIDs of participants currently connected in the given LiveKit room. */
    default Set<UUID> listParticipantIds(@NonNull UUID roomId) {
        return Set.of();
    }

    /** True if LiveKit currently reports this participant as connected (not DISCONNECTED / 404). */
    default boolean isParticipantConnected(@NonNull UUID roomId, @NonNull UUID userId) {
        return false;
    }

    /** The websocket URL clients connect to with a token from {@link #generateToken}. */
    String serverUrl();

    String generateToken(@NonNull UUID roomId, @NonNull UUID userId, boolean canPublish);

    default String generateToken(@NonNull UUID roomId, @NonNull UUID userId, boolean canPublish,
                                 @Nullable ParticipantPreview profile) {
        return generateToken(roomId, userId, canPublish);
    }

    default String generateToken(@NonNull UUID roomId, @NonNull UUID userId, boolean canPublish,
                                 @Nullable ParticipantPreview profile,
                                 @NonNull Map<String, String> attributes) {
        return generateToken(roomId, userId, canPublish, profile);
    }

    /** Grants or revokes publish rights of a participant that is already connected. Idempotent. */
    void setPublishPermission(@NonNull UUID roomId, @NonNull UUID userId, boolean canPublish);

    /** Atomically updates publish permission (if non-null) and server-authoritative participant attributes. */
    default void updateParticipantState(@NonNull UUID roomId, @NonNull UUID userId,
                                        @Nullable Boolean canPublish,
                                        @NonNull Map<String, String> attributes) {
        if (canPublish != null) {
            setPublishPermission(roomId, userId, canPublish);
        }
    }

    default void updateParticipantAttributes(@NonNull UUID roomId, @NonNull UUID userId,
                                             @NonNull Map<String, String> attributes) {
        updateParticipantState(roomId, userId, null, attributes);
    }

    /**
     * Mutes the participant's published microphone on the media server, so it stops reaching everyone at once. They can unmute
     * themselves again. Does nothing if they are not connected or publish no microphone.
     */
    void muteMicrophone(@NonNull UUID roomId, @NonNull UUID userId);

    /** (Un)subscribes one participant from the given tracks. An empty list does nothing. */
    void updateSubscriptions(@NonNull UUID roomId, @NonNull UUID userId, @NonNull List<String> trackSids, boolean subscribe);

    /** Disconnects a participant and revokes every token issued to them so far, so they cannot reconnect with one. */
    void removeParticipant(@NonNull UUID roomId, @NonNull UUID userId);

    /**
     * Pushes a room event to everyone in the room over LiveKit's reliable data channel, so clients update their UI without
     * polling. Best effort: a failure is logged and never fails the request that caused the event.
     */
    void broadcastRoomEvent(@NonNull RoomRealtimeEvent event);

    /** Waits for LiveKit to accept a room event, so durable callers can retry a failed send. */
    default void broadcastRoomEventAndWait(@NonNull RoomRealtimeEvent event) {
        broadcastRoomEvent(event);
    }

    /**
     * Pushes an ephemeral room event to a single participant over LiveKit's reliable data channel ({@code destinationIdentities}).
     * Never persisted in PostgreSQL and never triggers offline Web Push.
     */
    default void sendTargetedRoomEvent(@NonNull UUID roomId, @NonNull UUID targetUserId, @NonNull RoomRealtimeEvent event) {
    }

    /** The same for a change to the room's chat, on a topic of its own so a burst of comments never queues behind a stage change. */
    void broadcastChatEvent(@NonNull ChatEvent event);
}
