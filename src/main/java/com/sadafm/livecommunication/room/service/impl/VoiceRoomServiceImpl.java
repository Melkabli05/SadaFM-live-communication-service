package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.media.util.LiveKitParticipantAttributes;
import com.sadafm.livecommunication.notification.service.RoomNotificationService;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.participant.domain.ParticipantRole;
import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.RoomSettings;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.dto.request.CreateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.request.UpdateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.response.UserLivePresenceResponse;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.event.VoiceRoomClosed;
import com.sadafm.livecommunication.room.integration.PresenceVisibilityClient;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.room.repository.SpeakerProfileRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.cache.CacheManager;
import io.micronaut.cache.annotation.CacheInvalidate;
import io.micronaut.cache.annotation.Cacheable;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.data.model.CursoredPageable;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Sort;
import io.micronaut.http.client.exceptions.HttpClientException;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.sadafm.livecommunication.shared.config.CommunicationConstants.MAX_PAGE_SIZE;

@Singleton
@Slf4j
@RequiredArgsConstructor
class VoiceRoomServiceImpl implements VoiceRoomService {

    private static final String FEED_CACHE = "room-feed";
    private static final String EXPANDED_FEED_CACHE = "room-feed-expanded";
    private static final String ACTIVE_ROOM_IDS_CACHE = "active-room-ids";
    @SuppressWarnings("unchecked")
    private static final Class<CursoredPage<VoiceRoomResponse>> FEED_PAGE =
            (Class<CursoredPage<VoiceRoomResponse>>) (Class<?>) CursoredPage.class;
    @SuppressWarnings("unchecked")
    private static final Class<List<UUID>> ROOM_ID_LIST = (Class<List<UUID>>) (Class<?>) List.class;
    private static final Sort NEWEST_FIRST = Sort.of(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final VoiceRoomRepository rooms;
    private final StageRepository stage;
    private final LiveStatsRepository liveStats;
    private final PresenceRepository presence;
    private final PresenceVisibilityClient visibility;
    private final LeaseRepository leases;
    private final RosterRepository roster;
    private final SpeakerProfileRepository speakerProfiles;
    private final SpeakerProfileExpander speakerExpander;
    private final LiveKitGateway gateway;
    private final ApplicationEventPublisher<VoiceRoomClosed> closedEvents;
    private final RoomMapper mapper;
    private final RoomAccessValidator access;
    private final CacheManager<?> caches;
    private final RoomFeed feed;
    private final RoomEvents events;
    private final EngagementRepository engagement;
    private final HotSeatMicrophonePolicy microphonePolicy;
    private final RoomNotificationService notifications;
    private final Clock clock;

    @Override
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public RoomSessionResponse createRoom(UUID hostId, CreateVoiceRoomRequest request) {
        return rooms.findFirstByHostIdAndStatus(hostId, VoiceRoomStatus.ACTIVE)
                .map(existing -> rejoin(existing, hostId))
                .orElseGet(() -> open(hostId, request));
    }

    private RoomSessionResponse rejoin(VoiceRoom room, UUID hostId) {
        engagement.initialize(room.id(), room.hostId(), room.maxStageSeats());
        log.info("Host {} already has active room {}, re-joining it", hostId, room.id());
        return sessionFor(room, hostId, true);
    }

    private RoomSessionResponse open(UUID hostId, CreateVoiceRoomRequest request) {
        String title = sanitizeRequiredTitle(request.title());
        String topic = sanitizeOptionalTopic(request.topic());
        VoiceRoom saved = rooms.save(VoiceRoom.open(title, topic, hostId, request.targetLanguage(),
                request.nativeLanguage(), request.seatsOrDefault()));
        try {
            gateway.createRoom(saved.id());
            stage.initializeStage(saved.id(), hostId);
            engagement.initialize(saved.id(), hostId, saved.maxStageSeats());
            leases.refreshSoloTimer(saved.id());
        } catch (RuntimeException e) {
            rooms.deleteById(saved.id());
            throw e;
        }
        ParticipantPreview hostPreview = loadProfilePreview(hostId);
        Long seatJoinedAt = stage.seatJoinedAtMillis(saved.id(), hostId).orElse(null);
        Map<String, String> attributes = LiveKitParticipantAttributes.create(
                RoomAuthority.HOST,
                "ON_STAGE",
                hostPreview != null ? hostPreview.displayName() : null,
                hostPreview != null ? hostPreview.avatarUrl() : null,
                seatJoinedAt);
        String token = gateway.generateToken(saved.id(), hostId, true, hostPreview, attributes);
        log.info("Created voice room {} hosted by {}", saved.id(), hostId);
        VoiceRoomResponse opened = mapper.toResponse(saved, new RoomLiveStats(List.of(hostId), 0, 0));
        feed.opened(opened);
        notifications.notifyHostWentLive(hostId, saved.id(), saved.title(), saved.targetLanguage(), hostPreview);
        return new RoomSessionResponse(opened, gateway.serverUrl(), token, ParticipantRole.HOST, true, false, null);
    }

    @Override
    public CursoredPage<VoiceRoomResponse> listActiveRooms(@Nullable String targetLanguage, int size, @Nullable Instant afterCreatedAt,
                                                           @Nullable UUID afterId, boolean expandSpeakers) {
        if (!expandSpeakers) {
            return caches.getCache(FEED_CACHE).get(
                    Arrays.asList(targetLanguage, size, afterCreatedAt, afterId), FEED_PAGE,
                    () -> loadFeed(targetLanguage, size, afterCreatedAt, afterId));
        }
        return caches.getCache(EXPANDED_FEED_CACHE).get(
                Arrays.asList(targetLanguage, size, afterCreatedAt, afterId), FEED_PAGE,
                () -> {
                    CursoredPage<VoiceRoomResponse> page = caches.getCache(FEED_CACHE).get(
                            Arrays.asList(targetLanguage, size, afterCreatedAt, afterId), FEED_PAGE,
                            () -> loadFeed(targetLanguage, size, afterCreatedAt, afterId));
                    if (page.isEmpty()) {
                        return page;
                    }
                    return CursoredPage.of(speakerExpander.expandAll(page.getContent()), page.getPageable(), page.getCursors(), null);
                });
    }

    private CursoredPage<VoiceRoomResponse> loadFeed(@Nullable String targetLanguage, int size, @Nullable Instant afterCreatedAt,
                                                     @Nullable UUID afterId) {
        CursoredPageable pageable = afterCreatedAt == null || afterId == null
                ? CursoredPageable.from(size, NEWEST_FIRST)
                : CursoredPageable.from(0, Pageable.Cursor.of(afterCreatedAt, afterId), Pageable.Mode.CURSOR_NEXT, size, NEWEST_FIRST, false);
        CursoredPage<VoiceRoom> page = targetLanguage == null || targetLanguage.isBlank()
                ? rooms.findByStatus(VoiceRoomStatus.ACTIVE, pageable)
                : rooms.findByStatusAndTargetLanguage(VoiceRoomStatus.ACTIVE, targetLanguage, pageable);
        Map<UUID, RoomLiveStats> live = liveStats.find(page.getContent().stream().map(VoiceRoom::id).toList());
        return page.map(room -> mapper.toResponse(room, live.get(room.id())));
    }

    @Override
    public List<VoiceRoomResponse> openRooms(@Nullable String targetLanguage) {
        return speakerExpander.expandAll(loadFeed(targetLanguage, MAX_PAGE_SIZE, null, null).getContent());
    }

    @Override
    public VoiceRoomResponse getRoom(UUID roomId, boolean expandSpeakers) {
        VoiceRoomResponse room = toResponse(getRequiredActiveRoom(roomId));
        return expandSpeakers ? speakerExpander.expand(room) : room;
    }

    @Override
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
    public VoiceRoomResponse updateRoom(UUID roomId, UUID requesterId, UpdateVoiceRoomRequest request) {
        VoiceRoom room = loadForUpdate(roomId);
        access.requireHost(room, requesterId, "update room settings");
        String title = request.title() == null ? null : sanitizeRequiredTitle(request.title());
        String topic = sanitizeOptionalTopic(request.topic());
        VoiceRoom saved = rooms.update(room.withSettings(title, topic, request.maxStageSeats()));
        engagement.updateSettings(roomId, saved.hostId(), saved.maxStageSeats());
        VoiceRoomResponse updated = toResponse(saved);
        feed.updated(updated);
        events.announceSettings(roomId, new RoomSettings(saved.title(), saved.topic(), saved.maxStageSeats(), saved.hostId()));
        if (stage.pruneInvitesIfFull(roomId, saved.maxStageSeats())) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, null);
        }
        return updated;
    }

    private static String sanitizeRequiredTitle(String raw) {
        String cleaned = TextSanitizer.cleanSingleLine(raw);
        if (cleaned == null || cleaned.isEmpty()) {
            throw ProblemType.INVALID_INPUT.because("Room title must contain visible characters");
        }
        return cleaned;
    }

    @Nullable
    private static String sanitizeOptionalTopic(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = TextSanitizer.cleanSingleLine(raw);
        if (!raw.isEmpty() && (cleaned == null || cleaned.isEmpty())) {
            throw ProblemType.INVALID_INPUT.because("Room topic must contain visible characters or be empty");
        }
        return cleaned;
    }

    @Override
    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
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
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
    public void handOverRoom(UUID roomId, UUID fromHostId, UUID toUserId) {
        VoiceRoom room = loadForUpdate(roomId);
        if (!room.isHost(fromHostId)) {
            return;
        }
        VoiceRoom saved = rooms.update(room.withHost(toUserId));
        engagement.updateSettings(roomId, saved.hostId(), saved.maxStageSeats());
        boolean clearedRequests = stage.clearStageRequestsForUser(roomId, toUserId);
        gateway.updateParticipantAttributes(roomId, toUserId, Map.of("authority", RoomAuthority.HOST.name()));
        feed.updated(toResponse(saved));
        events.announceSettings(roomId, new RoomSettings(saved.title(), saved.topic(), saved.maxStageSeats(), saved.hostId()));
        events.announce(roomId, RoomEventType.HOST_TRANSFERRED, toUserId);
        if (clearedRequests) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, toUserId);
        }
        log.info("Room {} handed from {} to {}", roomId, fromHostId, toUserId);
    }

    @Override
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
    public void transferHost(UUID roomId, UUID currentHostId, UUID toUserId) {
        if (currentHostId.equals(toUserId)) {
            throw ProblemType.CANNOT_TRANSFER_HOST_TO_SELF.because("Choose a different participant to transfer the host role to");
        }
        VoiceRoom room = loadForUpdate(roomId);
        access.requireHost(room, currentHostId, "transfer host role");
        boolean targetPresent = roster.read(roomId).present().contains(toUserId);
        if (!targetPresent) {
            throw ProblemType.NOT_A_PARTICIPANT.because("User " + toUserId + " is not in this room");
        }
        VoiceRoom saved = rooms.update(room.withHost(toUserId));
        engagement.updateSettings(roomId, saved.hostId(), saved.maxStageSeats());
        boolean clearedRequests = stage.clearStageRequestsForUser(roomId, toUserId);
        gateway.updateParticipantAttributes(roomId, currentHostId,
                Map.of("authority", stage.isModerator(roomId, currentHostId)
                        ? RoomAuthority.MODERATOR.name() : RoomAuthority.MEMBER.name()));
        gateway.updateParticipantAttributes(roomId, toUserId, Map.of("authority", RoomAuthority.HOST.name()));
        VoiceRoomResponse updated = toResponse(saved);
        feed.updated(updated);
        events.announceSettings(roomId, new RoomSettings(saved.title(), saved.topic(), saved.maxStageSeats(), saved.hostId()));
        if (clearedRequests) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, toUserId);
        }
        log.info("Host of room {} transferred from {} to {}", roomId, currentHostId, toUserId);
    }

    @Override
    public List<UUID> openRoomIds() {
        return caches.getCache(ACTIVE_ROOM_IDS_CACHE)
                .get("all", ROOM_ID_LIST, () -> rooms.findIdByStatus(VoiceRoomStatus.ACTIVE));
    }

    @Override
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
    @CacheInvalidate(value = ACTIVE_ROOM_IDS_CACHE, all = true)
    public void eraseRoomsHostedBy(UUID hostId) {
        rooms.deleteByHostId(hostId);
    }

    @Override
    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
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
        notifications.notifyRoomDirectInvite(callerId, targetUserId, roomId, room.title(), loadProfilePreview(callerId));
    }

    @Override
    @Transactional
    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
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
    @CacheInvalidate(value = FEED_CACHE, all = true)
    @CacheInvalidate(value = EXPANDED_FEED_CACHE, all = true)
    void promoteNextSpeakerOrClose(UUID roomId) {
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
        return lookupActiveRoom(roomId).asOptional();
    }

    @Override
    public VoiceRoom getRequiredActiveRoom(UUID roomId) {
        return required(lookupActiveRoom(roomId).asOptional(), roomId);
    }

    private VoiceRoom loadForUpdate(UUID roomId) {
        return required(rooms.findByIdAndStatus(roomId, VoiceRoomStatus.ACTIVE), roomId);
    }

    private static VoiceRoom required(Optional<VoiceRoom> room, UUID roomId) {
        return room.orElseThrow(() -> ProblemType.VOICE_ROOM_NOT_FOUND.because("Voice room " + roomId + " does not exist or is closed"));
    }

    @Override
    public RoomSessionResponse sessionFor(VoiceRoom room, UUID userId, boolean onStage) {
        return sessionFor(room, userId, onStage, stage.isModerator(room.id(), userId));
    }

    @Override
    public RoomSessionResponse sessionFor(VoiceRoom room, UUID userId, boolean onStage, boolean isModerator) {
        var live = liveStats.findForSession(room.id(), userId);
        StageRepository.MuteState mute = onStage
                ? stage.muteState(room.id(), userId)
                : new StageRepository.MuteState(false, false);
        boolean canPublish = microphonePolicy.canPublish(
                room.id(), userId, room.hostId(), onStage, mute.hostMuted());
        RoomAuthority authority = room.isHost(userId) ? RoomAuthority.HOST
                : isModerator ? RoomAuthority.MODERATOR : RoomAuthority.MEMBER;
        String position = onStage
                ? "ON_STAGE"
                : (stage.isQueued(room.id(), userId) ? "QUEUED" : "AUDIENCE");
        Long seatJoinedAt = onStage ? stage.seatJoinedAtMillis(room.id(), userId).orElse(null) : null;
        ParticipantPreview profile = loadProfilePreview(userId);
        Map<String, String> attributes = LiveKitParticipantAttributes.create(
                authority,
                position,
                profile != null ? profile.displayName() : null,
                profile != null ? profile.avatarUrl() : null,
                seatJoinedAt);
        var seatPass = engagement.seatPass(room.id(), userId);
        if (seatPass != null && onStage) {
            var withSeatMode = new java.util.LinkedHashMap<>(attributes);
            withSeatMode.put("seatMode", "MICRO_MIC");
            withSeatMode.put("softExpiresAt", Long.toString(seatPass.softExpiresAt()));
            attributes = Map.copyOf(withSeatMode);
        }
        return new RoomSessionResponse(
                mapper.toResponse(room, live.stats()),
                gateway.serverUrl(),
                gateway.generateToken(room.id(), userId, canPublish, profile, attributes),
                room.roleOf(userId, onStage),
                canPublish,
                live.chatMuted(),
                mute.selfMuted(),
                mute.hostMuted(),
                null,
                isModerator);
    }

    @Override
    public Set<UUID> bannedRoomIds(UUID userId, Collection<UUID> roomIds) {
        return presence.findBannedRooms(userId, roomIds);
    }

    @Override
    public UserLivePresenceResponse getUserPresence(UUID userId) {
        UUID roomId = presence.findActiveRoomForUser(openRoomIds(), userId).orElse(null);
        return roomId != null && visibleUsers(List.of(userId)).contains(userId)
                ? new UserLivePresenceResponse(userId, true, roomId)
                : new UserLivePresenceResponse(userId, false, null);
    }

    @Override
    public List<UserLivePresenceResponse> getBatchPresence(Collection<UUID> userIds) {
        List<UUID> distinct = userIds.stream().distinct().toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        Map<UUID, UUID> active = presence.findActiveRoomsForUsers(openRoomIds(), distinct);
        Set<UUID> visible = visibleUsers(List.copyOf(active.keySet()));
        return distinct.stream()
                .map(id -> visible.contains(id)
                        ? new UserLivePresenceResponse(id, true, active.get(id))
                        : new UserLivePresenceResponse(id, false, null))
                .toList();
    }

    private Set<UUID> visibleUsers(List<UUID> active) {
        if (active.isEmpty()) {
            return Set.of();
        }
        try {
            return Set.copyOf(visibility.visibleUsers(active));
        } catch (HttpClientException e) {
            log.warn("Could not verify visibility for {} active users", active.size(), e);
            return Set.of();
        }
    }

    @Nullable
    private ParticipantPreview loadProfilePreview(UUID userId) {
        RoomSpeakerSummary summary = speakerProfiles.findSummaries(List.of(userId)).get(userId);
        if (summary == null) {
            return null;
        }
        return new ParticipantPreview(summary.id(), summary.displayName(), summary.avatarUrl(), summary.nativeLanguage(), false);
    }

    private VoiceRoomResponse toResponse(VoiceRoom room) {
        return mapper.toResponse(room, liveStats.find(List.of(room.id())).get(room.id()));
    }
}
