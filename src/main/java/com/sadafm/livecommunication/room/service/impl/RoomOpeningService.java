package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.notification.service.RoomNotificationService;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.participant.domain.ParticipantRole;
import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.dto.request.CreateVoiceRoomRequest;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.room.service.RoomParticipantAttributes;
import com.sadafm.livecommunication.shared.observability.BusinessMetrics;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.cache.annotation.CacheInvalidate;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class RoomOpeningService {

    private static final String ACTIVE_ROOM_IDS_CACHE = "active-room-ids";
    private static final String ACTIVE_HOST_INDEX = "idx_voice_rooms_one_active_per_host";

    private final VoiceRoomRepository rooms;
    private final RoomSessionFactory sessions;
    private final LiveKitGateway gateway;
    private final StageRepository stage;
    private final EngagementRepository engagement;
    private final LeaseRepository leases;
    private final RoomParticipantAttributes participantAttributes;
    private final RoomMapper mapper;
    private final RoomFeed feed;
    private final RoomNotificationService notifications;
    private final BusinessMetrics metrics;

    @CacheInvalidate(value = "room-feed", all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    RoomSessionResponse createRoom(UUID hostId, CreateVoiceRoomRequest request) {
        return rooms.findFirstByHostIdAndStatus(hostId, VoiceRoomStatus.ACTIVE)
                .map(existing -> rejoin(existing, hostId))
                .orElseGet(() -> open(hostId, request));
    }

    private RoomSessionResponse rejoin(VoiceRoom room, UUID hostId) {
        engagement.initialize(room.id(), room.hostId(), room.maxStageSeats());
        log.info("Host {} already has active room {}, re-joining it", hostId, room.id());
        return sessions.create(room, hostId, true);
    }

    private RoomSessionResponse open(UUID hostId, CreateVoiceRoomRequest request) {
        String title = RoomDetailsSanitizer.requiredTitle(request.title());
        String topic = RoomDetailsSanitizer.optionalTopic(request.topic());
        VoiceRoom saved;
        try {
            saved = rooms.save(VoiceRoom.open(title, topic, hostId, request.targetLanguage(),
                    request.nativeLanguage(), request.seatsOrDefault()));
        } catch (RuntimeException creationFailure) {
            if (!isActiveHostConflict(creationFailure)) {
                throw creationFailure;
            }
            return rejoinAfterConcurrentCreate(hostId, creationFailure);
        }
        ParticipantPreview hostPreview;
        RoomSessionResponse session;
        try {
            gateway.createRoom(saved.id());
            stage.initializeStage(saved.id(), hostId);
            engagement.initialize(saved.id(), hostId, saved.maxStageSeats());
            leases.refreshSoloTimer(saved.id());
            hostPreview = sessions.profilePreview(hostId);
            Long seatJoinedAt = stage.seatJoinedAtMillis(saved.id(), hostId).orElse(null);
            Map<String, String> attributes = participantAttributes.create(
                    saved.id(), hostId, RoomAuthority.HOST, "ON_STAGE", hostPreview, seatJoinedAt, true);
            String token = gateway.generateToken(saved.id(), hostId, true, hostPreview, attributes);
            var response = mapper.toResponse(saved, new RoomLiveStats(List.of(hostId), 0, 0));
            session = new RoomSessionResponse(response, gateway.serverUrl(), token, ParticipantRole.HOST, true, false, null);
        } catch (RuntimeException e) {
            rollbackRoomCreation(saved.id(), e);
            throw e;
        }

        metrics.roomCreated();
        log.info("Created voice room {} hosted by {}", saved.id(), hostId);
        publishOpenedRoom(session, saved, hostId, hostPreview);
        return session;
    }

    private RoomSessionResponse rejoinAfterConcurrentCreate(UUID hostId, RuntimeException creationFailure) {
        try {
            return rooms.findFirstByHostIdAndStatus(hostId, VoiceRoomStatus.ACTIVE)
                    .map(existing -> rejoin(existing, hostId))
                    .orElseThrow(() -> creationFailure);
        } catch (RuntimeException lookupFailure) {
            if (lookupFailure != creationFailure) {
                creationFailure.addSuppressed(lookupFailure);
            }
            throw creationFailure;
        }
    }

    private static boolean isActiveHostConflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException && "23505".equals(sqlException.getSQLState())
                    && sqlException.getMessage() != null && sqlException.getMessage().contains(ACTIVE_HOST_INDEX)) {
                return true;
            }
        }
        return false;
    }

    private void publishOpenedRoom(RoomSessionResponse session, VoiceRoom room, UUID hostId, ParticipantPreview hostPreview) {
        try {
            feed.opened(session.room());
        } catch (RuntimeException e) {
            log.warn("Could not publish the opened-room feed event for room {}", room.id(), e);
        }
        try {
            notifications.notifyHostWentLive(hostId, room.id(), room.title(), room.targetLanguage(), hostPreview);
        } catch (RuntimeException e) {
            log.warn("Could not queue the live-room notification for room {}", room.id(), e);
        }
    }

    private void rollbackRoomCreation(UUID roomId, RuntimeException cause) {
        attemptRollback(roomId, cause, "delete LiveKit room", () -> gateway.deleteRoom(roomId));
        attemptRollback(roomId, cause, "clear stage state", () -> stage.clear(roomId));
        attemptRollback(roomId, cause, "clear engagement state", () -> engagement.clear(roomId));
        attemptRollback(roomId, cause, "clear room leases", () -> leases.clearRoomLeases(roomId));
        attemptRollback(roomId, cause, "delete room record", () -> rooms.deleteById(roomId));
    }

    private static void attemptRollback(UUID roomId, RuntimeException cause, String action, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException cleanupFailure) {
            cause.addSuppressed(cleanupFailure);
            log.warn("Could not {} while rolling back room {}", action, roomId, cleanupFailure);
        }
    }

}
