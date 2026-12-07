package com.sadafm.livecommunication.media.integration.impl;

import com.sadafm.livecommunication.chat.domain.ChatEvent;
import com.sadafm.livecommunication.media.config.LiveKitConfig;
import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.room.domain.RoomRealtimeEvent;
import com.sadafm.livecommunication.shared.config.ProblemType;
import io.livekit.server.AccessToken;
import io.livekit.server.CanPublish;
import io.livekit.server.CanPublishData;
import io.livekit.server.CanPublishSources;
import io.livekit.server.CanSubscribe;
import io.livekit.server.CanUpdateOwnMetadata;
import io.livekit.server.Hidden;
import io.livekit.server.RoomJoin;
import io.livekit.server.RoomName;
import io.livekit.server.RoomServiceClient;
import io.livekit.server.ServerError;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.Async;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import livekit.LivekitModels.DataPacket;
import livekit.LivekitModels.ParticipantInfo;
import livekit.LivekitModels.ParticipantPermission;
import livekit.LivekitModels.TrackInfo;
import livekit.LivekitModels.TrackSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import retrofit2.Call;
import retrofit2.Response;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@link LiveKitGateway} backed by LiveKit access tokens and the Room Service API. The SDK returns a Retrofit {@code Call}
 * that sends nothing until it is executed, so every operation goes through {@link #execute}.
 */
@Singleton
@Slf4j
@RequiredArgsConstructor
class LiveKitGatewayImpl implements LiveKitGateway {

    private static final String ROOM_EVENTS_TOPIC = "room-events";
    private static final String CHAT_TOPIC = "room-chat";
    /** The name of the microphone source in a join token's canPublishSources grant. */
    private static final String MICROPHONE_SOURCE = "microphone";

    private final LiveKitConfig properties;
    private final RoomServiceClient roomService;
    private final Clock clock;
    private final ObjectMapper json;

    @Override
    public void createRoom(UUID roomId) {
        // name, emptyTimeout, maxParticipants, nodeId, metadata, minPlayoutDelay, maxPlayoutDelay, syncStreams, departureTimeout
        execute(roomService.createRoom(roomId.toString(), properties.emptyRoomTimeoutSeconds(), null, null, null, null, null, null,
                        properties.departureRoomTimeoutSeconds()),
                "create room");
    }

    @Override
    public Set<UUID> listActiveRoomIds() {
        var response = execute(roomService.listRooms(), "list rooms");
        if (response == null || response.body() == null) {
            return Set.of();
        }
        Set<UUID> ids = new HashSet<>();
        for (livekit.LivekitModels.Room room : response.body()) {
            try {
                ids.add(UUID.fromString(room.getName()));
            } catch (IllegalArgumentException _) {
                // Ignore non-UUID rooms not created by this service.
            }
        }
        return Set.copyOf(ids);
    }

    @Override
    public Set<UUID> listParticipantIds(UUID roomId) {
        var response = execute(roomService.listParticipants(roomId.toString()), "list participants");
        if (response == null || !response.isSuccessful() || response.body() == null) {
            return Set.of();
        }
        Set<UUID> ids = new HashSet<>();
        for (ParticipantInfo info : response.body()) {
            if (info.getState() == ParticipantInfo.State.DISCONNECTED) {
                continue;
            }
            try {
                ids.add(UUID.fromString(info.getIdentity()));
            } catch (IllegalArgumentException _) {
                // Ignore non-UUID identities.
            }
        }
        return Set.copyOf(ids);
    }

    @Override
    public boolean isParticipantConnected(UUID roomId, UUID userId) {
        var response = execute(roomService.getParticipant(roomId.toString(), userId.toString()), "get participant");
        return response.isSuccessful()
                && response.body() != null
                && response.body().getState() != ParticipantInfo.State.DISCONNECTED;
    }

    @Override
    public void deleteRoom(UUID roomId) {
        execute(roomService.deleteRoom(roomId.toString()), "delete room");
    }

    @Override
    public String serverUrl() {
        return properties.url();
    }

    @Override
    public String generateToken(UUID roomId, UUID userId, boolean canPublish) {
        return token(roomId.toString(), userId, canPublish, null, Map.of());
    }

    @Override
    public String generateToken(UUID roomId, UUID userId, boolean canPublish, @Nullable ParticipantPreview profile) {
        return token(roomId.toString(), userId, canPublish, profile, Map.of());
    }

    @Override
    public String generateToken(UUID roomId, UUID userId, boolean canPublish,
                                @Nullable ParticipantPreview profile, Map<String, String> attributes) {
        return token(roomId.toString(), userId, canPublish, profile, attributes);
    }

    @Override
    public void setPublishPermission(UUID roomId, UUID userId, boolean canPublish) {
        updateParticipantState(roomId, userId, canPublish, Map.of());
    }

    @Override
    public void updateParticipantState(UUID roomId, UUID userId, @Nullable Boolean canPublish, Map<String, String> attributes) {
        ParticipantPermission permission = null;
        if (canPublish != null) {
            // The media server enforces this, not the client: a speaker may publish a microphone and nothing else,
            // nobody may write to the data channel, and nobody is hidden from the room roster.
            permission = ParticipantPermission.newBuilder()
                    .setCanSubscribe(true)
                    .setCanPublish(canPublish)
                    .addAllCanPublishSources(canPublish ? List.of(TrackSource.MICROPHONE) : List.of())
                    .setCanPublishData(false)
                    .setCanUpdateMetadata(false)
                    .setHidden(false)
                    .build();
        }
        Map<String, String> attrs = attributes.isEmpty() ? null : attributes;
        if (permission == null && attrs == null) {
            return;
        }
        // 404 = participant not connected right now; permissions/attributes apply via the token on next join.
        execute(roomService.updateParticipant(roomId.toString(), userId.toString(), null, null, permission, attrs),
                "update participant state");
    }

    @Override
    public void muteMicrophone(UUID roomId, UUID userId) {
        // 404 = not connected right now: there is no microphone to mute.
        var participant = execute(roomService.getParticipant(roomId.toString(), userId.toString()), "get participant");
        if (participant.body() == null) {
            return;
        }
        for (TrackInfo track : participant.body().getTracksList()) {
            if (track.getSource() == TrackSource.MICROPHONE && !track.getMuted()) {
                execute(roomService.mutePublishedTrack(roomId.toString(), userId.toString(), track.getSid(), true), "mute microphone");
            }
        }
    }

    @Override
    public void updateSubscriptions(UUID roomId, UUID userId, List<String> trackSids, boolean subscribe) {
        if (trackSids.isEmpty()) {
            return;
        }
        execute(roomService.updateSubscriptions(roomId.toString(), userId.toString(), trackSids, subscribe), "update subscriptions");
    }

    @Override
    public void removeParticipant(UUID roomId, UUID userId) {
        // revokeTokenTs is Unix SECONDS: LiveKit rejects anything not within 60 s of its own clock, so milliseconds fail.
        execute(roomService.removeParticipant(roomId.toString(), userId.toString(), clock.instant().getEpochSecond()), "remove participant");
    }

    /**
     * Runs on its own thread: a room event is a hint that is allowed to fail, so the person whose action caused it should not wait for a
     * round trip to the media server. Each event carries the state it announces and a timestamp, so clients keep the newest if two arrive out of order.
     */
    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void broadcastRoomEvent(RoomRealtimeEvent event) {
        broadcast(event.roomId(), ROOM_EVENTS_TOPIC, event, event.type(), List.of());
    }

    @Override
    public void broadcastRoomEventAndWait(RoomRealtimeEvent event) {
        execute(roomService.sendData(event.roomId().toString(), toJson(event), DataPacket.Kind.RELIABLE,
                        List.of(), List.of(), ROOM_EVENTS_TOPIC),
                "send data message");
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void sendTargetedRoomEvent(UUID roomId, UUID targetUserId, RoomRealtimeEvent event) {
        broadcast(roomId, ROOM_EVENTS_TOPIC, event, event.type(), List.of(targetUserId.toString()));
    }

    @Override
    @Async(TaskExecutors.VIRTUAL)
    public void broadcastChatEvent(ChatEvent event) {
        broadcast(event.roomId(), CHAT_TOPIC, event, event.type(), List.of());
    }

    private void broadcast(UUID roomId, String topic, Object event, Object type, List<String> destinationIdentities) {
        try {
            // SDK parameter order: destination SIDs, then destination identities; both empty means everyone in the room.
            execute(roomService.sendData(roomId.toString(), toJson(event), DataPacket.Kind.RELIABLE, List.of(), destinationIdentities, topic),
                    "send data message");
        } catch (RuntimeException e) {
            log.warn("Could not broadcast {} to room {}", type, roomId, e);
        }
    }

    private byte[] toJson(Object message) {
        try {
            return json.writeValueAsBytes(message);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String token(String roomName, UUID userId, boolean canPublish,
                         @Nullable ParticipantPreview profile, Map<String, String> attributes) {
        var token = new AccessToken(properties.apiKey(), properties.apiSecret());
        token.setIdentity(userId.toString());
        token.setExpiration(Date.from(clock.instant().plus(properties.tokenTtl())));
        if (profile != null && profile.displayName() != null) {
            token.setName(profile.displayName());
            token.setMetadata(new String(toJson(profile), StandardCharsets.UTF_8));
        }
        if (attributes != null && !attributes.isEmpty()) {
            attributes.forEach((key, value) -> {
                if (key != null && value != null && !value.isEmpty()) {
                    token.getAttributes().put(key, value);
                }
            });
        }
        // Enforced by the media server whatever a modified client does with the token:
        // Hidden(false) guarantees the participant is visible in room.remoteParticipants on every connected client.
        token.addGrants(
                new RoomJoin(true),
                new RoomName(roomName),
                new Hidden(false),
                new CanSubscribe(true),
                new CanPublish(canPublish),
                new CanPublishSources(canPublish ? List.of(MICROPHONE_SOURCE) : List.of()),
                new CanPublishData(false),
                new CanUpdateOwnMetadata(false));
        return token.toJwt();
    }

    /** Runs the call; a 404 is tolerated (callers treat it as "nothing to do"), other failures become a 502. */
    private static <T> Response<T> execute(Call<T> call, String operation) {
        try {
            Response<T> response = call.execute();
            if (!response.isSuccessful() && response.code() != HttpStatus.NOT_FOUND.getCode()) {
                ServerError error = ServerError.from(response);   // LiveKit's own error code and message
                String reason = error != null ? error.getCode() + ": " + error.getMessage() : "HTTP " + response.code();
                log.warn("LiveKit failed to {}: {}", operation, reason);
                throw ProblemType.MEDIA_SERVER_ERROR.because("LiveKit failed to " + operation + " (" + reason + ")");
            }
            return response;
        } catch (IOException e) {
            log.warn("LiveKit unreachable while trying to {}", operation, e);
            throw ProblemType.MEDIA_SERVER_UNREACHABLE.because("LiveKit unreachable while trying to " + operation);
        }
    }
}
