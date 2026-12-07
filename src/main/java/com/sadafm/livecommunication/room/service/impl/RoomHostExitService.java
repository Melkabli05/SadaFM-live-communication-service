package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomSettings;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.event.VoiceRoomClosed;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class RoomHostExitService {

    private final VoiceRoomRepository rooms;
    private final RosterRepository roster;
    private final EngagementRepository engagement;
    private final LeaseRepository leases;
    private final StageRepository stage;
    private final LiveKitGateway gateway;
    private final RoomFeed feed;
    private final RoomEvents events;
    private final ApplicationEventPublisher<VoiceRoomClosed> closedEvents;
    private final RoomMapper mapper;
    private final LiveStatsRepository liveStats;
    private final Clock clock;

    @Transactional
    public void handleHostExit(UUID roomId, UUID hostId, @Nullable UUID successorUserId, boolean abruptExpiry) {
        exit(roomId, hostId, successorUserId, abruptExpiry);
    }

    @Transactional
    public void handleHostLeaseExpired(UUID roomId) {
        rooms.findByIdAndStatus(roomId, VoiceRoomStatus.ACTIVE)
                .ifPresent(room -> exit(roomId, room.hostId(), null, true));
    }

    private void exit(UUID roomId, UUID hostId, @Nullable UUID successorUserId, boolean abruptExpiry) {
        VoiceRoom room = loadForUpdate(roomId);
        if (!room.isHost(hostId)) {
            return;
        }

        RosterRepository.HostExitOutcome outcome = roster.exitHost(roomId, hostId, successorUserId, abruptExpiry);
        switch (outcome.action()) {
            case CLOSE -> closeRoomIfActive(roomId);
            case CLOSE_HOST_ABSENT -> {
                events.announce(roomId, RoomEventType.ROOM_CLOSED_HOST_ABSENT, hostId);
                closeRoomIfActive(roomId);
            }
            case NEED_SUCCESSOR -> throw ProblemType.HOST_SUCCESSOR_REQUIRED
                    .because("Choose a participant to take over as host before leaving");
            case SUCCESSOR_NOT_IN_ROOM -> throw ProblemType.SUCCESSOR_NOT_IN_ROOM
                    .because("That participant is no longer in the room");
            case TRANSFER -> transferAfterHostExit(room, outcome, hostId, abruptExpiry);
        }
    }

    private void transferAfterHostExit(VoiceRoom room, RosterRepository.HostExitOutcome outcome, UUID hostId,
                                      boolean abruptExpiry) {
        UUID roomId = room.id();
        UUID nextHostId = outcome.nextHostId();
        VoiceRoom saved = rooms.update(room.withHost(nextHostId));
        engagement.updateSettings(roomId, saved.hostId(), saved.maxStageSeats());
        leases.deleteHostLease(roomId);
        stage.clearUserMuteStates(roomId, hostId);
        boolean clearedRequests = stage.clearStageRequestsForUser(roomId, nextHostId);
        if (!outcome.nextHostWasOnStage()) {
            stage.clearUserMuteStates(roomId, nextHostId);
        }
        long seatJoinedAt = stage.seatJoinedAtMillis(roomId, nextHostId).orElseGet(clock::millis);
        gateway.updateParticipantState(
                roomId,
                nextHostId,
                outcome.nextHostWasOnStage() ? null : true,
                Map.of(
                        "authority", RoomAuthority.HOST.name(),
                        "position", "ON_STAGE",
                        "seatJoinedAt", Long.toString(seatJoinedAt)));
        if (!abruptExpiry) {
            gateway.removeParticipant(roomId, hostId);
        }
        feed.updated(mapper.toResponse(saved, liveStats.find(List.of(roomId)).get(roomId)));
        events.announceSettings(roomId, new RoomSettings(saved.title(), saved.topic(), saved.maxStageSeats(), saved.hostId()));
        events.announce(roomId, RoomEventType.HOST_TRANSFERRED, nextHostId);
        if (!outcome.nextHostWasOnStage() || clearedRequests) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, nextHostId);
        }
        log.info("Host of room {} exited (abrupt={}); transferred host to {}", roomId, abruptExpiry, nextHostId);
    }

    private void closeRoomIfActive(UUID roomId) {
        if (rooms.closeIfActive(roomId) > 0) {
            closedEvents.publishEvent(new VoiceRoomClosed(roomId));
            log.info("Closed inactive/finished voice room {}", roomId);
        }
    }

    private VoiceRoom loadForUpdate(UUID roomId) {
        return rooms.findByIdAndStatusForUpdate(roomId, VoiceRoomStatus.ACTIVE)
                .orElseThrow(() -> ProblemType.VOICE_ROOM_NOT_FOUND
                        .because("Voice room " + roomId + " does not exist or is closed"));
    }
}
