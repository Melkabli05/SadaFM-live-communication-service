package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomMutationOutboxEntry;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.event.VoiceRoomClosed;
import com.sadafm.livecommunication.room.repository.RoomMutationOutboxRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.shared.config.ProblemType;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class RoomHostExitService {

    private final VoiceRoomRepository rooms;
    private final RosterRepository roster;
    private final RoomMutationOutboxRepository outbox;
    private final RoomEvents events;
    private final ApplicationEventPublisher<VoiceRoomClosed> closedEvents;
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
            case TRANSFER -> transferHost(room, hostId, outcome, abruptExpiry);
        }
    }

    private void transferHost(VoiceRoom room, UUID formerHostId, RosterRepository.HostExitOutcome outcome,
                              boolean abruptExpiry) {
        rooms.update(room.withHost(outcome.nextHostId()));
        outbox.save(RoomMutationOutboxEntry.hostExit(room.id(), formerHostId, outcome.nextHostId(), abruptExpiry,
                outcome.nextHostWasOnStage(), outcome.nextHostSeatJoinedAtMillis(), clock.instant()));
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
