package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.notification.service.RoomNotificationService;
import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.RoomSettings;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.dto.request.CreateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.request.UpdateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.event.VoiceRoomClosed;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.cache.annotation.CacheInvalidate;
import io.micronaut.cache.annotation.Cacheable;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class VoiceRoomServiceImpl implements VoiceRoomService {

    private static final String ACTIVE_ROOM_IDS_CACHE = "active-room-ids";

    private final VoiceRoomRepository rooms;
    private final RoomOpeningService roomOpening;
    private final RoomFeedQueryService feedQueries;
    private final RoomHostTransferService hostTransfers;
    private final RoomMutationService roomMutations;
    private final RoomMutationOutboxProcessor mutationOutbox;
    private final RoomSessionFactory sessions;
    private final ActiveRoomIndex activeRoomIndex;
    private final StageRepository stage;
    private final EngagementRepository engagement;
    private final LiveStatsRepository liveStats;
    private final PresenceRepository presence;
    private final LeaseRepository leases;
    private final RosterRepository roster;
    private final SpeakerProfileExpander speakerExpander;
    private final LiveKitGateway gateway;
    private final ApplicationEventPublisher<VoiceRoomClosed> closedEvents;
    private final RoomMapper mapper;
    private final RoomAccessValidator access;
    private final RoomFeed feed;
    private final RoomEvents events;
    private final RoomNotificationService notifications;
    private final Clock clock;

    @Override
    public RoomSessionResponse createRoom(UUID hostId, CreateVoiceRoomRequest request) {
        return roomOpening.createRoom(hostId, request);
    }

    @Override
    public CursoredPage<VoiceRoomResponse> listActiveRooms(@Nullable String targetLanguage, int size, @Nullable Instant afterCreatedAt,
                                                           @Nullable UUID afterId, boolean expandSpeakers) {
        return feedQueries.listActiveRooms(targetLanguage, size, afterCreatedAt, afterId, expandSpeakers);
    }

    @Override
    public List<VoiceRoomResponse> openRooms(@Nullable String targetLanguage) {
        return feedQueries.openRooms(targetLanguage);
    }

    @Override
    public VoiceRoomResponse getRoom(UUID roomId, boolean expandSpeakers) {
        VoiceRoomResponse room = toResponse(required(lookupActiveRoom(roomId).asOptional(), roomId));
        return expandSpeakers ? speakerExpander.expand(room) : room;
    }

    @Override
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    public VoiceRoomResponse updateRoom(UUID roomId, UUID requesterId, UpdateVoiceRoomRequest request) {
        VoiceRoom saved = roomMutations.updateSettings(roomId, requesterId, request);
        mutationOutbox.processRoom(roomId);
        return roomResponseAfterMutation(saved);
    }

    @Override
    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public void closeRoom(UUID roomId, UUID requesterId) {
        VoiceRoom room = loadForUpdate(roomId);
        access.requireHost(room, requesterId, "close this room");
        if (rooms.closeIfActive(roomId) == 0) {
            throw ProblemType.VOICE_ROOM_NOT_FOUND.because("Voice room " + roomId + " does not exist or is closed");
        }
        closedEvents.publishEvent(new VoiceRoomClosed(roomId));
        log.info("Closed voice room {} by host {}", roomId, requesterId);
    }

    @Override
    public List<UUID> activeRoomIdsHostedBy(UUID hostId) {
        return rooms.findByHostIdAndStatus(hostId, VoiceRoomStatus.ACTIVE).stream().map(VoiceRoom::id).toList();
    }

    @Override
    public void handOverRoom(UUID roomId, UUID fromHostId, UUID toUserId) {
        hostTransfers.handOverRoom(roomId, fromHostId, toUserId);
    }

    @Override
    public void transferHost(UUID roomId, UUID currentHostId, UUID toUserId) {
        hostTransfers.transferHost(roomId, currentHostId, toUserId);
    }

    @Override
    public List<UUID> openRoomIds() {
        return activeRoomIndex.findOpenRoomIds();
    }

    @Override
    @CacheInvalidate(value = "room-feed", all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public void eraseRoomsHostedBy(UUID hostId) {
        rooms.deleteByHostId(hostId);
    }

    @Override
    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public void closeRoomIfActive(UUID roomId) {
        if (rooms.closeIfActive(roomId) > 0) {
            closedEvents.publishEvent(new VoiceRoomClosed(roomId));
            log.info("Closed inactive/finished voice room {}", roomId);
        }
    }

    @Override
    public void keepalive(UUID roomId, UUID hostId) {
        VoiceRoom room = getRequiredActiveRoom(roomId);
        access.requireHost(room, hostId, "keep this room alive");
        leases.clearIdleWarning(roomId);
        if (presence.count(roomId) <= 1) {
            leases.refreshSoloTimer(roomId);
        }
    }

    @Override
    public void inviteUserToRoom(UUID roomId, UUID callerId, UUID targetUserId) {
        if (callerId.equals(targetUserId)) {
            throw ProblemType.INVALID_INPUT.because("You cannot invite yourself to a room");
        }
        VoiceRoom room = getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, callerId);
        if (presence.isBanned(roomId, targetUserId)) {
            throw ProblemType.KICKED_FROM_ROOM.because("That user was removed from this room");
        }
        notifications.notifyRoomDirectInvite(callerId, targetUserId, roomId, room.title(), sessions.profilePreview(callerId));
    }

    @Override
    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public void handleHostExit(UUID roomId, UUID hostId, @Nullable UUID successorUserId, boolean abruptExpiry) {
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
            case TRANSFER -> {
                UUID nextHostId = outcome.nextHostId();
                VoiceRoom saved = rooms.update(room.withHost(nextHostId));
                engagement.updateSettings(roomId, saved.hostId(), saved.maxStageSeats());
                leases.deleteHostLease(roomId);
                stage.clearUserMuteStates(roomId, hostId);
                boolean clearedRequests = stage.clearStageRequestsForUser(roomId, nextHostId);
                if (!outcome.nextHostWasOnStage()) {
                    stage.clearUserMuteStates(roomId, nextHostId);
                }
                Long seatJoinedAt = stage.seatJoinedAtMillis(roomId, nextHostId).orElseGet(clock::millis);
                gateway.updateParticipantState(
                        roomId,
                        nextHostId,
                        !outcome.nextHostWasOnStage() ? true : null,
                        Map.of(
                                "authority", RoomAuthority.HOST.name(),
                                "position", "ON_STAGE",
                                "seatJoinedAt", Long.toString(seatJoinedAt)));
                if (!abruptExpiry) {
                    gateway.removeParticipant(roomId, hostId);
                }
                feed.updated(toResponse(saved));
                events.announceSettings(roomId, new RoomSettings(saved.title(), saved.topic(), saved.maxStageSeats(), saved.hostId()));
                events.announce(roomId, RoomEventType.HOST_TRANSFERRED, nextHostId);
                if (!outcome.nextHostWasOnStage() || clearedRequests) {
                    events.announceStage(roomId, RoomEventType.STAGE_UPDATED, nextHostId);
                }
                log.info("Host of room {} exited (abrupt={}); transferred host to {}", roomId, abruptExpiry, nextHostId);
            }
        }
    }

    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public void handleHostLeaseExpired(UUID roomId) {
        Optional<VoiceRoom> maybeRoom = rooms.findByIdAndStatus(roomId, VoiceRoomStatus.ACTIVE);
        if (maybeRoom.isEmpty()) {
            return;
        }
        handleHostExit(roomId, maybeRoom.get().hostId(), null, true);
    }

    @Cacheable(value = "room-metadata", atomic = true)
    RoomLookup lookupActiveRoom(UUID roomId) {
        return new RoomLookup(rooms.findByIdAndStatus(roomId, VoiceRoomStatus.ACTIVE).orElse(null));
    }

    record RoomLookup(@Nullable VoiceRoom room) {
        Optional<VoiceRoom> asOptional() {
            return Optional.ofNullable(room);
        }
    }

    @Override
    public Optional<VoiceRoom> findActiveRoom(UUID roomId) {
        return rooms.findByIdAndStatus(roomId, VoiceRoomStatus.ACTIVE);
    }

    @Override
    public VoiceRoom getRequiredActiveRoom(UUID roomId) {
        return required(rooms.findByIdAndStatus(roomId, VoiceRoomStatus.ACTIVE), roomId);
    }

    private VoiceRoom loadForUpdate(UUID roomId) {
        return required(rooms.findByIdAndStatusForUpdate(roomId, VoiceRoomStatus.ACTIVE), roomId);
    }

    private static VoiceRoom required(Optional<VoiceRoom> room, UUID roomId) {
        return room.orElseThrow(() -> ProblemType.VOICE_ROOM_NOT_FOUND.because("Voice room " + roomId + " does not exist or is closed"));
    }

    @Override
    public RoomSessionResponse sessionFor(VoiceRoom room, UUID userId, boolean onStage) {
        return sessions.create(room, userId, onStage);
    }

    @Override
    public RoomSessionResponse sessionFor(VoiceRoom room, UUID userId, boolean onStage, boolean isModerator) {
        return sessions.create(room, userId, onStage, isModerator);
    }

    private VoiceRoomResponse toResponse(VoiceRoom room) {
        return mapper.toResponse(room, liveStats.find(List.of(room.id())).get(room.id()));
    }

    private VoiceRoomResponse roomResponseAfterMutation(VoiceRoom room) {
        try {
            return toResponse(room);
        } catch (RuntimeException e) {
            log.warn("Room {} was updated, but live stats are unavailable ({})", room.id(), e.getClass().getSimpleName());
            return mapper.toResponse(room, RoomLiveStats.EMPTY);
        }
    }
}
