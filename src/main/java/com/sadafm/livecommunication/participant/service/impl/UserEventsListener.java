package com.sadafm.livecommunication.participant.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.domain.UserEvent;
import com.sadafm.livecommunication.participant.service.ParticipantService;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.repository.SpeakerProfileRepository;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.room.service.HostSuccession;
import com.sadafm.livecommunication.room.service.RoomEvents;
import io.micronaut.configuration.lettuce.pubsub.annotation.MessageChannel;
import io.micronaut.configuration.lettuce.pubsub.annotation.RedisListener;
import io.micronaut.messaging.annotation.MessageBody;
import io.micronaut.scheduling.TaskExecutors;
import jakarta.inject.Named;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

@RedisListener
@Slf4j
class UserEventsListener {

    static final String CHANNEL = "user-events";

    private final VoiceRoomService rooms;
    private final HostSuccession succession;
    private final ParticipantService participants;
    private final PresenceRepository presence;
    private final SpeakerProfileRepository speakerProfiles;
    private final LiveKitGateway gateway;
    private final RoomEvents events;
    private final ExecutorService background;

    UserEventsListener(VoiceRoomService rooms, HostSuccession succession, ParticipantService participants,
                       PresenceRepository presence, SpeakerProfileRepository speakerProfiles,
                       LiveKitGateway gateway, RoomEvents events,
                       @Named(TaskExecutors.VIRTUAL) ExecutorService background) {
        this.rooms = rooms;
        this.succession = succession;
        this.participants = participants;
        this.presence = presence;
        this.speakerProfiles = speakerProfiles;
        this.gateway = gateway;
        this.events = events;
        this.background = background;
    }

    @MessageChannel(CHANNEL)
    void receive(@MessageBody UserEvent event) {
        if (event.isDeletion()) {
            background.execute(() -> clean(event));
        } else if (event.isProfileUpdated()) {
            background.execute(() -> broadcastProfileUpdate(event));
        }
    }

    private void broadcastProfileUpdate(UserEvent event) {
        UUID userId = event.userId();
        try {
            presence.findActiveRoomForUser(rooms.openRoomIds(), userId).ifPresent(roomId -> {
                RoomSpeakerSummary summary = speakerProfiles.findSummaries(List.of(userId)).get(userId);
                Map<String, String> attrs = new LinkedHashMap<>();
                String avatarUrl = event.avatar() != null ? event.avatar() : (summary != null ? summary.avatarUrl() : null);
                if (avatarUrl != null) {
                    attrs.put("avatarUrl", avatarUrl);
                }
                if (summary != null && summary.displayName() != null && !summary.displayName().isBlank()) {
                    attrs.put("displayName", summary.displayName());
                }
                if (!attrs.isEmpty()) {
                    gateway.updateParticipantAttributes(roomId, userId, attrs);
                }
                if (avatarUrl != null) {
                    events.announceParticipantProfileUpdate(roomId, userId, avatarUrl);
                }
            });
        } catch (RuntimeException e) {
            log.warn("Could not broadcast profile update for user {}", userId, e);
        }
    }

    private void clean(UserEvent event) {
        step("hand over or close the rooms hosted by", event, () -> succession.retire(event.userId()));
        step("remove from the rooms of other people", event, () -> participants.removeFromAllRooms(event.userId()));
        step("erase the rooms hosted by", event, () -> rooms.eraseRoomsHostedBy(event.userId()));
    }

    private void step(String what, UserEvent event, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("Could not {} deleted user {}", what, event.userId(), e);
        }
    }
}