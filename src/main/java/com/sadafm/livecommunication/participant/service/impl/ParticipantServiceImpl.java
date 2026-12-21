package com.sadafm.livecommunication.participant.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.domain.AudiencePage;
import com.sadafm.livecommunication.participant.domain.Participant;
import com.sadafm.livecommunication.participant.dto.ParticipantMapper;
import com.sadafm.livecommunication.participant.dto.response.ParticipantResponse;
import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.participant.dto.response.RoomSnapshotResponse;
import com.sadafm.livecommunication.participant.repository.RoomJoinRepository;
import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.participant.service.ParticipantService;
import com.sadafm.livecommunication.presence.domain.PresenceStatus;
import com.sadafm.livecommunication.presence.event.LeaseExpired;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.SpeakerProfileRepository;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.room.service.RoomParticipantAttributes;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.observability.BusinessMetrics;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import com.sadafm.livecommunication.stage.service.StageService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class ParticipantServiceImpl implements ParticipantService {

    private final VoiceRoomService rooms;
    private final StageService stages;
    private final StageRepository stage;
    private final PresenceRepository presence;
    private final LeaseRepository leases;
    private final RosterRepository rosterRepository;
    private final RoomJoinRepository roomJoin;
    private final LiveKitGateway gateway;
    private final RoomMapper roomMapper;
    private final ParticipantMapper participantMapper;
    private final RoomAccessValidator access;
    private final RoomEvents events;
    private final RoomFeed roomFeed;
    private final RoomParticipantAttributes participantAttributes;
    private final EngagementRepository engagement;
    private final HotSeatMicrophonePolicy microphonePolicy;
    private final BusinessMetrics metrics;
    private final SpeakerProfileRepository speakerProfiles;

    @Override
    public RoomSessionResponse joinRoom(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        engagement.ensureInitialized(roomId, room.hostId(), room.maxStageSeats());
        var join = roomJoin.enter(roomId, userId, room.isHost(userId), room.maxStageSeats())
                .orElseThrow(() -> ProblemType.KICKED_FROM_ROOM.because(userId + " was removed from this room by the host"));
        if (join.restoredSeat()) {
            events.announce(roomId, RoomEventType.SPEAKER_RECONNECTED, userId);
        }
        StageRepository.MuteState muteState = join.onStage()
                ? stage.muteState(roomId, userId)
                : new StageRepository.MuteState(false, false);
        boolean isHostMuted = muteState.hostMuted();
        boolean isSelfMuted = muteState.selfMuted();
        boolean canPublishAudio = microphonePolicy.canPublish(
                roomId, userId, room.hostId(), join.onStage(), isHostMuted);

        RoomAuthority authority = room.isHost(userId) ? RoomAuthority.HOST
                : join.moderator() ? RoomAuthority.MODERATOR : RoomAuthority.MEMBER;
        String position = join.onStage()
                ? "ON_STAGE"
                : (stage.isQueued(roomId, userId) ? "QUEUED" : "AUDIENCE");
        metrics.roomJoined(switch (position) {
            case "ON_STAGE" -> "on_stage";
            case "QUEUED" -> "queued";
            default -> "audience";
        });
        Long seatJoinedAt = join.onStage() ? stage.seatJoinedAtMillis(roomId, userId).orElse(null) : null;
        var profile = join.joiningProfile();
        Map<String, String> attributes = participantAttributes.create(
                roomId,
                userId,
                authority,
                position,
                profile,
                seatJoinedAt,
                join.onStage());

        return new RoomSessionResponse(
                roomMapper.toResponse(room, join.stats()),
                gateway.serverUrl(),
                gateway.generateToken(roomId, userId, canPublishAudio, profile, attributes),
                room.roleOf(userId, join.onStage()),
                canPublishAudio,
                join.snapshot().chat().muted(),
                isSelfMuted,
                isHostMuted,
                join.snapshot(),
                join.moderator());
    }

    @Override
    public RoomSnapshotResponse snapshot(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        engagement.ensureInitialized(roomId, room.hostId(), room.maxStageSeats());
        var state = roomJoin.read(roomId, userId, room.isHost(userId))
                .orElseThrow(() -> ProblemType.NOT_IN_ROOM.because(userId + " has not joined room " + roomId));
        return new RoomSnapshotResponse(roomMapper.toResponse(room, state.stats()),
                room.roleOf(userId, state.onStage()), state.snapshot(), state.moderator());
    }

    @Override
    public void leaveRoom(UUID roomId, UUID userId) {
        leaveRoom(roomId, userId, null);
    }

    @Override
    public void leaveRoom(UUID roomId, UUID userId, @Nullable UUID successorUserId) {
        if (isHost(roomId, userId)) {
            rooms.handleHostExit(roomId, userId, successorUserId, false);
            return;
        }
        RosterRepository.Departure left = rosterRepository.leave(roomId, userId);
        if (left.wasInvited()) {
            events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, userId);
        }
        if (left.wasQueued()) {
            events.announceStage(roomId, RoomEventType.HAND_LOWERED, userId);
        }
        if (left.wasPresent()) {
            events.userLeft(roomId, userId);
        }
        if (!left.onStage()) {
            return;
        }
        stages.vacateSeat(roomId, userId);
    }

    @Override
    public void removeFromAllRooms(UUID userId) {
        for (UUID roomId : rooms.openRoomIds()) {
            RosterRepository.Departure left = rosterRepository.leave(roomId, userId);
            if (!left.wasPresent() && !left.onStage() && !left.wasQueued() && !left.wasInvited()) {
                continue;
            }
            if (left.wasInvited()) {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, userId);
            }
            if (left.wasQueued()) {
                events.announceStage(roomId, RoomEventType.HAND_LOWERED, userId);
            }
            if (left.wasPresent()) {
                events.userLeft(roomId, userId);
            }
            if (left.onStage() && !isHost(roomId, userId)) {
                stages.vacateSeat(roomId, userId);
            }
            gateway.removeParticipant(roomId, userId);
            log.info("Removed deleted account {} from room {}", userId, roomId);
        }
    }

    @Override
    public void kickParticipant(UUID roomId, UUID hostId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireCanKick(room, hostId, targetUserId);
        access.requireInRoom(roomId, targetUserId);
        presence.ban(roomId, targetUserId);
        // The ban is already in Redis. Invalidate immediately, even if media cleanup is slow.
        roomFeed.accessChanged(roomId, targetUserId);
        gateway.removeParticipant(roomId, targetUserId);
        leaveRoom(roomId, targetUserId);
        log.info("Host {} kicked participant {} from room {}", hostId, targetUserId, roomId);
    }

    @Override
    public void handleMediaDisconnected(UUID roomId, UUID userId) {
        Optional<VoiceRoom> room = rooms.findActiveRoom(roomId);
        if (room.isEmpty()) {
            return;
        }
        // Multi-tab / duplicate-login guard: when LiveKit kicks an older session with DUPLICATE_IDENTITY,
        // the newer session is still connected in LiveKit — ignore the stale disconnect webhook.
        try {
            if (gateway.isParticipantConnected(roomId, userId)) {
                log.debug("Ignoring participant_left for {} in room {}: still connected in LiveKit", userId, roomId);
                return;
            }
        } catch (RuntimeException e) {
            log.warn("Could not verify LiveKit connection state for {} in room {}; proceeding with disconnect handling", userId, roomId, e);
        }

        if (room.get().isHost(userId)) {
            dropPresence(roomId, userId);
            leases.createHostLeaseWithExpiry(roomId).ifPresent(expiresAt -> {
                log.info("Host {} media dropped in room {}. Starting host grace lease until {}.", userId, roomId, expiresAt);
                events.announceWithExpiry(roomId, RoomEventType.HOST_RECONNECTING, userId, expiresAt);
            });
        } else if (stage.isOnStage(roomId, userId)) {
            leases.createWithExpiry(roomId, userId).ifPresent(expiresAt -> {
                log.info("Speaker {} media dropped in room {}. Starting stage grace lease until {}.", userId, roomId, expiresAt);
                events.announceWithExpiry(roomId, RoomEventType.SPEAKER_RECONNECTING, userId, expiresAt);
            });
        } else {
            dropPresence(roomId, userId);
            if (stage.cancelInvite(roomId, userId)) {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, userId);
            }
            if (stage.removeHandRaise(roomId, userId)) {
                events.announceStage(roomId, RoomEventType.HAND_LOWERED, userId);
            }
        }
        if (presence.count(roomId) == 1) {
            leases.refreshSoloTimer(roomId);
        }
    }

    @Override
    public void handleMediaConnected(UUID roomId, UUID userId) {
        Optional<VoiceRoom> room = rooms.findActiveRoom(roomId);
        if (room.isEmpty() || presence.isBanned(roomId, userId)) {
            return;
        }
        if (presence.connected(roomId, userId)) {
            events.userJoined(roomId, userId);
        }
        if (room.get().isHost(userId)) {
            if (leases.deleteHostLease(roomId)) {
                events.announce(roomId, RoomEventType.HOST_RECONNECTED, userId);
            }
        } else if (leases.delete(roomId, userId)) {
            events.announce(roomId, RoomEventType.SPEAKER_RECONNECTED, userId);
        }
        long count = presence.count(roomId);
        if (count > 1) {
            leases.clearSoloAndIdleTimers(roomId);
        } else if (count == 1) {
            leases.refreshSoloTimer(roomId);
        }
    }

    /** A speaker's grace lease ran out (reported by the Redis expiry listener): the seat goes back to the stage. */
    @EventListener
    void onLeaseExpired(LeaseExpired event) {
        if (!isActiveRoomWithoutHost(event.roomId(), event.userId())) {
            return;
        }
        log.info("Grace lease expired for speaker {} in room {}. Evicting from stage.", event.userId(), event.roomId());
        stages.vacateSeat(event.roomId(), event.userId());
        dropPresence(event.roomId(), event.userId());
    }

    @Override
    public List<ParticipantResponse> listParticipants(UUID roomId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        RosterRepository.Roster roster = rosterRepository.read(roomId);
        Set<UUID> speakers = new HashSet<>(roster.speakers());
        Set<UUID> moderators = roster.moderators();
        return participantMapper.toParticipantResponses(roster.present().stream()
                .map(userId -> new Participant(userId,
                        room.roleOf(userId, speakers.contains(userId)),
                        roster.reconnecting().contains(userId) ? PresenceStatus.RECONNECTING : PresenceStatus.ACTIVE,
                        moderators.contains(userId)))
                .toList());
    }

    @Override
    public AudiencePage audience(UUID roomId, UUID userId, UUID cursor, @Nullable String query) {
        var room = rooms.getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, userId);
        if (query == null || query.isBlank()) {
            return roomJoin.audience(roomId, cursor);
        }
        if (query.length() > 64) {
            throw ProblemType.INVALID_INPUT.because("Room participant search must be at most 64 characters");
        }

        var roster = rosterRepository.read(roomId);
        var candidates = roster.present().stream().filter(id -> !id.equals(userId)).toList();
        var profiles = speakerProfiles.findSummaries(candidates);
        return RoomParticipantSearch.page(room, roster, candidates, profiles, cursor, query);
    }

    private void dropPresence(UUID roomId, UUID userId) {
        if (presence.remove(roomId, userId)) {
            events.userLeft(roomId, userId);
        }
    }

    private boolean isHost(UUID roomId, UUID userId) {
        return rooms.findActiveRoom(roomId).filter(room -> room.isHost(userId)).isPresent();
    }

    /** True if the room is still open and the user is not its host (whose seat is permanent). */
    private boolean isActiveRoomWithoutHost(UUID roomId, UUID userId) {
        return rooms.findActiveRoom(roomId).filter(room -> !room.isHost(userId)).isPresent();
    }
}
