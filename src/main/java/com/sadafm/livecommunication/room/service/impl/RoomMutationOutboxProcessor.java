package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomMutationOutboxEntry;
import com.sadafm.livecommunication.room.domain.RoomMutationOperation;
import com.sadafm.livecommunication.room.domain.RoomSettings;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.room.repository.RoomMutationOutboxRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
@Slf4j
class RoomMutationOutboxProcessor {

    private static final int MAX_BATCH_SIZE = 50;
    private static final int MAX_RETRY_SECONDS = 300;

    private final RoomMutationOutboxRepository outbox;
    private final VoiceRoomRepository rooms;
    private final EngagementRepository engagement;
    private final PresenceRepository presence;
    private final StageRepository stage;
    private final LiveKitGateway gateway;
    private final RoomFeed feed;
    private final RoomEvents events;
    private final RoomMapper mapper;
    private final LiveStatsRepository liveStats;

    @Scheduled(fixedDelay = "${voice-room.mutation-outbox-poll:2s}", initialDelay = "2s")
    @ExecuteOn(TaskExecutors.VIRTUAL)
    void processPending() {
        for (int i = 0; i < MAX_BATCH_SIZE; i++) {
            if (!processOne(null)) {
                return;
            }
        }
    }

    void processRoom(UUID roomId) {
        for (int i = 0; i < MAX_BATCH_SIZE && processOne(roomId); i++) {
        }
    }

    private boolean processOne(@Nullable UUID roomId) {
        RoomMutationOutboxEntry entry;
        try {
            entry = outbox.claimNext(roomId).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Could not claim a pending room mutation ({})", e.getClass().getSimpleName());
            return false;
        }
        if (entry == null) {
            return false;
        }

        try {
            apply(entry);
            outbox.deleteById(entry.id());
        } catch (RuntimeException e) {
            int delaySeconds = retryDelay(entry.attempts());
            try {
                outbox.retry(entry.id(), delaySeconds, e.getClass().getSimpleName());
                log.warn("Room mutation {} for room {} will retry in {} seconds ({})", entry.operation(), entry.roomId(),
                        delaySeconds, e.getClass().getSimpleName());
            } catch (RuntimeException retryFailure) {
                log.warn("Could not reschedule room mutation {} for room {} ({})", entry.operation(), entry.roomId(),
                        retryFailure.getClass().getSimpleName());
            }
            return false;
        }
        return true;
    }

    private void apply(RoomMutationOutboxEntry entry) {
        VoiceRoom room = rooms.findByIdAndStatus(entry.roomId(), VoiceRoomStatus.ACTIVE).orElse(null);
        if (room == null) {
            return;
        }

        engagement.updateSettings(room.id(), room.hostId(), room.maxStageSeats());
        RoomMutationOperation operation = RoomMutationOperation.valueOf(entry.operation());
        boolean announceStage = false;
        switch (operation) {
            case SETTINGS -> {
                boolean seatLimitReduced = entry.previousMaxStageSeats() > room.maxStageSeats();
                if (seatLimitReduced) {
                    stage.pruneInvitesIfFull(room.id(), room.maxStageSeats());
                    announceStage = true;
                }
            }
            case TRANSFER, HANDOVER -> {
                stage.clearStageRequestsForUser(room.id(), entry.targetUserId());
                announceStage = true;
                updateAuthority(room, entry.formerHostId());
                updateAuthority(room, entry.targetUserId());
            }
            case HOST_EXIT -> {
                applyHostExit(room, entry);
                announceStage = true;
            }
            default -> throw new IllegalStateException("Unsupported room mutation: " + entry.operation());
        }

        feed.updatedAndWait(mapper.toResponse(room, liveStats.find(List.of(room.id())).get(room.id())));
        events.announceSettingsAndWait(room.id(),
                new RoomSettings(room.title(), room.topic(), room.maxStageSeats(), room.hostId()));
        if ((operation == RoomMutationOperation.HANDOVER || operation == RoomMutationOperation.HOST_EXIT)
                && room.isHost(entry.targetUserId())) {
            events.announceAndWait(room.id(), RoomEventType.HOST_TRANSFERRED, entry.targetUserId());
        }
        if (announceStage) {
            events.announceStageAndWait(room.id(), RoomEventType.STAGE_UPDATED, entry.targetUserId());
        }
    }

    private void applyHostExit(VoiceRoom room, RoomMutationOutboxEntry entry) {
        UUID formerHostId = Objects.requireNonNull(entry.formerHostId());
        UUID nextHostId = Objects.requireNonNull(entry.targetUserId());
        boolean nextHostWasOnStage = Boolean.TRUE.equals(entry.targetWasOnStage());
        long seatJoinedAt = Objects.requireNonNull(entry.targetSeatJoinedAtMillis());

        if (room.isHost(nextHostId)) {
            gateway.updateParticipantState(
                    room.id(),
                    nextHostId,
                    nextHostWasOnStage ? null : true,
                    Map.of(
                            "authority", RoomAuthority.HOST.name(),
                            "position", "ON_STAGE",
                            "seatJoinedAt", Long.toString(seatJoinedAt)));
        }
        if (!Boolean.TRUE.equals(entry.hostExitAbrupt()) && !room.isHost(formerHostId)
                && !presence.isPresent(room.id(), formerHostId)) {
            gateway.removeParticipant(room.id(), formerHostId);
        }
    }

    private void updateAuthority(VoiceRoom room, @Nullable UUID userId) {
        if (userId == null || !gateway.isParticipantConnected(room.id(), userId)) {
            return;
        }
        RoomAuthority authority = room.isHost(userId) ? RoomAuthority.HOST
                : stage.isModerator(room.id(), userId) ? RoomAuthority.MODERATOR : RoomAuthority.MEMBER;
        gateway.updateParticipantAttributes(room.id(), userId, Map.of("authority", authority.name()));
    }

    private static int retryDelay(int attempts) {
        return Math.min(MAX_RETRY_SECONDS, 1 << Math.min(attempts, 8));
    }
}
