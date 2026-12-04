package com.sadafm.livecommunication.stage.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.shared.config.CommunicationConstants;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.stage.domain.NetworkMode;
import com.sadafm.livecommunication.stage.dto.request.NetworkModeRequest;
import com.sadafm.livecommunication.stage.dto.response.StageResponse;
import com.sadafm.livecommunication.stage.event.StageInviteExpired;
import com.sadafm.livecommunication.stage.repository.PrunedTrackRepository;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import com.sadafm.livecommunication.stage.repository.StageRepository.HandRaiseOutcome;
import com.sadafm.livecommunication.stage.repository.StageRepository.InviteAcceptanceOutcome;
import com.sadafm.livecommunication.stage.repository.StageRepository.InviteOutcome;
import com.sadafm.livecommunication.stage.service.StageService;
import com.sadafm.livecommunication.stage.dto.StageMapper;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.zalando.problem.ThrowableProblem;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class StageServiceImpl implements StageService {

    private final VoiceRoomService rooms;
    private final StageRepository stage;
    private final LeaseRepository leases;
    private final PresenceRepository presence;
    private final PrunedTrackRepository prunedTracks;
    private final LiveKitGateway gateway;
    private final StageMapper mapper;
    private final RoomAccessValidator access;
    private final RoomEvents events;
    private final Clock clock;

    @Override
    public RoomSessionResponse claimStageSeat(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, userId);
        access.requireModeratorOrHost(room, userId, "claim a stage seat directly");
        if (!tryClaimSeatWithReconciliation(room, userId)) {
            throw ProblemType.STAGE_FULL.because("All " + room.maxStageSeats() + " stage seats are taken");
        }
        configureStageSeat(room, userId);
        events.announceStage(roomId, RoomEventType.STAGE_UPDATED, null);
        return rooms.sessionFor(room, userId, true, !room.isHost(userId));
    }

    @Override
    public void leaveStageSeat(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireCanLeaveStage(room, userId);
        gateway.updateParticipantState(roomId, userId, false, Map.of(
                "position", "AUDIENCE",
                "seatJoinedAt", "",
                "seatMode", "",
                "softExpiresAt", ""));
        vacateSeat(roomId, userId);
    }

    @Override
    public void vacateSeat(UUID roomId, UUID userId) {
        stage.clearUserMuteStates(roomId, userId);
        stage.releaseSeatOnly(roomId, userId);
        events.announceStage(roomId, RoomEventType.STAGE_UPDATED, null);
    }

    @Override
    public void raiseHand(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, userId);
        if (room.isHost(userId)) {
            throw ProblemType.CANNOT_RAISE_HAND.because("Hosts and moderators join the stage directly without raising a hand");
        }
        switch (stage.raiseHand(roomId, userId)) {
            case MODERATOR -> throw ProblemType.CANNOT_RAISE_HAND.because("Hosts and moderators join the stage directly without raising a hand");
            case ALREADY_ON_STAGE -> throw ProblemType.ALREADY_ON_STAGE.because(userId + " is already on stage");
            case ALREADY_QUEUED -> { }
            case QUEUED -> {
                try {
                    gateway.updateParticipantAttributes(roomId, userId, Map.of("position", "QUEUED"));
                } catch (RuntimeException e) {
                    stage.removeHandRaise(roomId, userId);
                    throw e;
                }
                events.announceStage(roomId, RoomEventType.HAND_RAISED, userId);
            }
        }
    }

    @Override
    public void lowerHand(UUID roomId, UUID userId) {
        rooms.getRequiredActiveRoom(roomId);
        if (stage.removeHandRaise(roomId, userId)) {
            if (!stage.isOnStage(roomId, userId)) {
                gateway.updateParticipantAttributes(roomId, userId, Map.of("position", "AUDIENCE"));
            }
            events.announceStage(roomId, RoomEventType.HAND_LOWERED, userId);
        }
    }

    @Override
    public void dismissHandRaise(UUID roomId, UUID moderatorId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireModeratorOrHost(room, moderatorId, "dismiss raised hands");
        if (stage.removeHandRaise(roomId, targetUserId)) {
            if (!stage.isOnStage(roomId, targetUserId)) {
                gateway.updateParticipantAttributes(roomId, targetUserId, Map.of("position", "AUDIENCE"));
            }
            events.announceStage(roomId, RoomEventType.HAND_LOWERED, targetUserId);
        }
    }

    @Override
    public void promoteToStage(UUID roomId, UUID hostId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireModeratorOrHost(room, hostId, "promote listeners to the stage");
        try {
            access.requireInRoom(roomId, targetUserId);
            if (!gateway.isParticipantConnected(roomId, targetUserId)) {
                throw ProblemType.NOT_IN_ROOM.because(targetUserId + " is not connected to LiveKit in room " + roomId);
            }
        } catch (ThrowableProblem problem) {
            boolean handChanged = stage.removeHandRaise(roomId, targetUserId);
            boolean inviteChanged = stage.cancelInvite(roomId, targetUserId);
            if (handChanged) {
                events.announceStage(roomId, RoomEventType.HAND_LOWERED, targetUserId);
            } else if (inviteChanged) {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, targetUserId);
            }
            throw problem;
        }
        boolean hadRaisedHand = stage.isQueued(roomId, targetUserId);
        if (!tryClaimSeatWithReconciliation(room, targetUserId)) {
            throw ProblemType.STAGE_FULL.because("All " + room.maxStageSeats() + " stage seats are taken");
        }
        configureStageSeat(room, targetUserId);
        events.announceStage(roomId, RoomEventType.STAGE_UPDATED, targetUserId);
        if (hadRaisedHand) {
            events.announceTargeted(roomId, RoomEventType.HAND_RAISE_APPROVED, targetUserId);
        }
        log.info("Moderator/Host {} promoted user {} to stage in room {}", hostId, targetUserId, roomId);
    }

    @Override
    public void inviteToStage(UUID roomId, UUID moderatorId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireModeratorOrHost(room, moderatorId, "invite listeners to the stage");
        try {
            access.requireInRoom(roomId, targetUserId);
        } catch (ThrowableProblem problem) {
            if (stage.cancelInvite(roomId, targetUserId)) {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, targetUserId);
            }
            throw problem;
        }
        InviteOutcome outcome = stage.inviteToStage(roomId, moderatorId, targetUserId, room.maxStageSeats());
        if (outcome == InviteOutcome.STAGE_FULL && reconcileGhostSpeakers(room)) {
            outcome = stage.inviteToStage(roomId, moderatorId, targetUserId, room.maxStageSeats());
        }
        switch (outcome) {
            case ALREADY_ON_STAGE -> throw ProblemType.ALREADY_ON_STAGE.because(targetUserId + " is already on stage");
            case ALREADY_PENDING -> throw ProblemType.STAGE_INVITE_ALREADY_PENDING.because(targetUserId + " already has a pending stage invitation");
            case STAGE_FULL -> throw ProblemType.STAGE_FULL.because("All " + room.maxStageSeats() + " stage seats are taken");
            case INVITED -> {
                events.announceStage(roomId, RoomEventType.STAGE_INVITED, targetUserId);
                events.announceTargeted(roomId, RoomEventType.STAGE_INVITED, targetUserId);
                log.info("Moderator/Host {} invited user {} to stage in room {}", moderatorId, targetUserId, roomId);
            }
        }
    }

    @Override
    public void cancelStageInvite(UUID roomId, UUID moderatorId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireModeratorOrHost(room, moderatorId, "cancel stage invitations");
        if (stage.cancelInvite(roomId, targetUserId)) {
            events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, targetUserId);
        }
    }

    @Override
    public RoomSessionResponse acceptStageInvite(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, userId);
        if (stage.speakerIds(roomId).size() >= room.maxStageSeats()) {
            reconcileGhostSpeakers(room);
        }
        InviteAcceptanceOutcome outcome = stage.acceptStageInvite(roomId, userId, room.maxStageSeats());
        return switch (outcome) {
            case EXPIRED -> {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_EXPIRED, userId);
                throw ProblemType.STAGE_INVITE_NOT_FOUND.because("Stage invitation has expired or was cancelled");
            }
            case STAGE_FULL -> {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, userId);
                throw ProblemType.STAGE_FULL.because("All " + room.maxStageSeats() + " stage seats are taken");
            }
            case ALREADY_SEATED -> {
                syncOnStageParticipant(room, userId);
                events.announceStage(roomId, RoomEventType.STAGE_UPDATED, userId);
                yield rooms.sessionFor(room, userId, true, stage.isModerator(roomId, userId));
            }
            case SEATED -> {
                configureStageSeat(room, userId);
                events.announceStage(roomId, RoomEventType.STAGE_UPDATED, userId);
                log.info("User {} accepted stage invite in room {}", userId, roomId);
                yield rooms.sessionFor(room, userId, true, stage.isModerator(roomId, userId));
            }
        };
    }

    @Override
    public void declineStageInvite(UUID roomId, UUID userId) {
        rooms.getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, userId);
        if (stage.cancelInvite(roomId, userId)) {
            events.announceStage(roomId, RoomEventType.STAGE_INVITE_DECLINED, userId);
        }
    }

    @EventListener
    void onStageInviteExpired(StageInviteExpired event) {
        if (rooms.findActiveRoom(event.roomId()).isEmpty()) {
            return;
        }
        if (stage.removeExpiredInvite(event.roomId(), event.userId())) {
            events.announceStage(event.roomId(), RoomEventType.STAGE_INVITE_EXPIRED, event.userId());
        }
    }

    @Override
    public void muteSpeaker(UUID roomId, UUID hostId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireCanModerateTarget(room, hostId, targetUserId, "mute speakers");
        stage.muteByHost(roomId, targetUserId);
        try {
            gateway.muteMicrophone(roomId, targetUserId);
            gateway.setPublishPermission(roomId, targetUserId, false);
        } catch (RuntimeException e) {
            stage.unmuteByHost(roomId, targetUserId);
            throw e;
        }
        events.announceStage(roomId, RoomEventType.SPEAKER_MUTED, targetUserId);
        log.info("Moderator/Host {} muted speaker {} in room {}", hostId, targetUserId, roomId);
    }

    @Override
    public void unmuteSpeaker(UUID roomId, UUID moderatorId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireCanModerateTarget(room, moderatorId, targetUserId, "unmute speakers");
        stage.unmuteByHost(roomId, targetUserId);
        try {
            gateway.setPublishPermission(roomId, targetUserId, true);
        } catch (RuntimeException e) {
            stage.muteByHost(roomId, targetUserId);
            throw e;
        }
        events.announceStage(roomId, RoomEventType.SPEAKER_UNMUTED, targetUserId);
        log.info("Moderator/Host {} unmuted speaker {} in room {}", moderatorId, targetUserId, roomId);
    }

    @Override
    public void demoteToListener(UUID roomId, UUID hostId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireCanModerateTarget(room, hostId, targetUserId, "demote speakers");
        leaveStageSeat(roomId, targetUserId);
        log.info("Moderator/Host {} demoted speaker {} to listener in room {}", hostId, targetUserId, roomId);
    }

    @Override
    public void setModerator(UUID roomId, UUID hostId, UUID targetUserId, boolean moderator) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireHost(room, hostId, "manage moderators");
        access.requireInRoom(roomId, targetUserId);
        if (room.isHost(targetUserId)) {
            throw ProblemType.HOST_CANNOT_LEAVE_STAGE.because("The host already has full room permissions");
        }
        if (moderator && !stage.isModerator(roomId, targetUserId)
                && stage.moderators(roomId).size() >= CommunicationConstants.MAX_MODERATORS) {
            throw ProblemType.MODERATOR_LIMIT_REACHED.because("A room can have at most "
                    + CommunicationConstants.MAX_MODERATORS + " moderators");
        }
        boolean changed = moderator
                ? stage.addModerator(roomId, targetUserId)
                : stage.removeModerator(roomId, targetUserId);
        if (changed) {
            try {
                gateway.updateParticipantAttributes(roomId, targetUserId,
                        Map.of("authority", moderator ? "MODERATOR" : "MEMBER"));
            } catch (RuntimeException e) {
                if (moderator) {
                    stage.removeModerator(roomId, targetUserId);
                } else {
                    stage.addModerator(roomId, targetUserId);
                }
                throw e;
            }
            events.announce(roomId, moderator ? RoomEventType.MODERATOR_ASSIGNED : RoomEventType.MODERATOR_REVOKED, targetUserId);
        }
    }

    @Override
    public void setSelfMuted(UUID roomId, UUID userId, boolean muted) {
        rooms.getRequiredActiveRoom(roomId);
        if (!stage.isOnStage(roomId, userId)) {
            throw ProblemType.NOT_IN_ROOM.because("Only seated speakers can update microphone mute state.");
        }
        stage.setSelfMuted(roomId, userId, muted);
    }

    @Override
    public void updateNetworkMode(UUID roomId, UUID userId, NetworkModeRequest request) {
        rooms.getRequiredActiveRoom(roomId);
        access.requireInRoom(roomId, userId);
        if (request.mode() == NetworkMode.LOW_BANDWIDTH) {
            prunedTracks.add(roomId, userId, request.secondaryTrackSidsToDrop());
            gateway.updateSubscriptions(roomId, userId, request.secondaryTrackSidsToDrop(), false);
            gateway.updateSubscriptions(roomId, userId, request.primaryTrackSidsToKeep(), true);
        } else {
            Set<String> restore = new LinkedHashSet<>(prunedTracks.take(roomId, userId));
            restore.addAll(request.secondaryTrackSidsToDrop());
            gateway.updateSubscriptions(roomId, userId, List.copyOf(restore), true);
        }
    }

    @Override
    public StageResponse getStage(UUID roomId) {
        rooms.getRequiredActiveRoom(roomId);
        return mapper.toResponse(stage.snapshot(roomId));
    }

    private void syncOnStageParticipant(VoiceRoom room, UUID userId) {
        UUID roomId = room.id();
        String authority = room.isHost(userId) ? "HOST" : (stage.isModerator(roomId, userId) ? "MODERATOR" : "MEMBER");
        long joinedAt = stage.seatJoinedAtMillis(roomId, userId).orElseGet(clock::millis);
        gateway.updateParticipantState(roomId, userId, true, Map.of(
                "authority", authority,
                "position", "ON_STAGE",
                "seatJoinedAt", Long.toString(joinedAt),
                "seatMode", "",
                "softExpiresAt", ""));
    }

    private void configureStageSeat(VoiceRoom room, UUID userId) {
        try {
            stage.clearUserMuteStates(room.id(), userId);
            stage.setSelfMuted(room.id(), userId, true);
            syncOnStageParticipant(room, userId);
        } catch (RuntimeException failure) {
            rollbackStageSeat(room.id(), userId, failure);
            throw failure;
        }
    }

    private void rollbackStageSeat(UUID roomId, UUID userId, RuntimeException failure) {
        try {
            stage.releaseSeatOnly(roomId, userId);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
        try {
            stage.clearUserMuteStates(roomId, userId);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
        try {
            gateway.updateParticipantState(roomId, userId, false, Map.of(
                    "position", "AUDIENCE",
                    "seatJoinedAt", "",
                    "seatMode", "",
                    "softExpiresAt", ""));
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }

    private boolean tryClaimSeatWithReconciliation(VoiceRoom room, UUID userId) {
        return stage.tryClaimStageSeat(room.id(), userId, room.maxStageSeats())
                || (reconcileGhostSpeakers(room) && stage.tryClaimStageSeat(room.id(), userId, room.maxStageSeats()));
    }

    /**
     * Lazy self-heal: compares Redis stage seats against LiveKit's live participant list and evicts any non-host speaker
     * who is absent from LiveKit and holds no active grace lease.
     */
    private boolean reconcileGhostSpeakers(VoiceRoom room) {
        UUID roomId = room.id();
        List<UUID> speakers = stage.speakerIds(roomId);
        if (speakers.isEmpty()) {
            return false;
        }
        Set<UUID> liveIds;
        try {
            liveIds = gateway.listParticipantIds(roomId);
        } catch (RuntimeException e) {
            log.warn("Could not list LiveKit participants for ghost-seat reconciliation in room {}", roomId, e);
            return false;
        }
        Set<UUID> activeLeases = leases.activeSpeakerLeases(roomId, speakers);
        boolean evicted = false;
        for (UUID speakerId : speakers) {
            if (room.isHost(speakerId) || liveIds.contains(speakerId) || activeLeases.contains(speakerId)) {
                continue;
            }
            if (stage.releaseSeatOnly(roomId, speakerId)) {
                stage.clearUserMuteStates(roomId, speakerId);
                presence.remove(roomId, speakerId);
                evicted = true;
                log.info("Lazy self-heal evicted ghost speaker {} from room {}", speakerId, roomId);
            }
        }
        if (evicted) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, null);
        }
        return evicted;
    }
}
