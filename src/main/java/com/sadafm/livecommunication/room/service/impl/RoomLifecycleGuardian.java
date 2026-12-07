package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.presence.event.HostLeaseExpired;
import com.sadafm.livecommunication.presence.event.IdleWarningExpired;
import com.sadafm.livecommunication.presence.event.SoloRoomExpired;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Handles background room lifecycle safeguards: host grace-lease expiry (succession or closure),
 * solo-room inactivity countdowns, and periodic LiveKit reconciliation for missed webhooks.
 */
@Singleton
@Slf4j
@RequiredArgsConstructor
class RoomLifecycleGuardian {

    private static final Duration RECONCILE_MIN_AGE = Duration.ofMinutes(2);

    private final VoiceRoomService voiceRooms;
    private final VoiceRoomRepository rooms;
    private final PresenceRepository presence;
    private final LeaseRepository leases;
    private final StageRepository stage;
    private final LiveKitGateway gateway;
    private final RoomEvents events;
    private final Clock clock;

    @EventListener
    void onHostLeaseExpired(HostLeaseExpired event) {
        voiceRooms.handleHostLeaseExpired(event.roomId());
    }

    @EventListener
    void onSoloRoomExpired(SoloRoomExpired event) {
        voiceRooms.findActiveRoom(event.roomId()).ifPresent(room -> {
            if (presence.count(room.id()) <= 1 && leases.createIdleWarning(room.id())) {
                log.info("Solo room {} idle; sending 60s warning to host {}", room.id(), room.hostId());
                events.announce(room.id(), RoomEventType.ROOM_IDLE_WARNING, room.hostId());
            }
        });
    }

    @EventListener
    void onIdleWarningExpired(IdleWarningExpired event) {
        voiceRooms.findActiveRoom(event.roomId()).ifPresent(room -> {
            if (presence.count(room.id()) <= 1) {
                log.info("Solo room {} idle warning expired; closing room", room.id());
                voiceRooms.closeRoomIfActive(room.id());
            }
        });
    }

    @Scheduled(fixedDelay = "10m", initialDelay = "2m")
    void reconcileAbandonedRooms() {
        List<VoiceRoom> activeRooms = rooms.findByStatus(VoiceRoomStatus.ACTIVE);
        if (activeRooms.isEmpty()) {
            return;
        }
        Set<UUID> liveRooms;
        try {
            liveRooms = gateway.listActiveRoomIds();
        } catch (RuntimeException e) {
            log.warn("Skipping room reconciliation sweep: could not list LiveKit rooms", e);
            return;
        }
        Instant cutoff = clock.instant().minus(RECONCILE_MIN_AGE);
        for (VoiceRoom room : activeRooms) {
            Instant created = room.createdAt();
            if (created == null || !created.isBefore(cutoff)) {
                continue;
            }
            if (!liveRooms.contains(room.id())) {
                log.info("Reconciliation sweep closing orphaned room {} missing from LiveKit", room.id());
                voiceRooms.closeRoomIfActive(room.id());
                continue;
            }
            reconcileActiveRoomRoster(room);
        }
    }

    private void reconcileActiveRoomRoster(VoiceRoom room) {
        UUID roomId = room.id();
        Set<UUID> liveIds;
        try {
            liveIds = gateway.listParticipantIds(roomId);
        } catch (RuntimeException e) {
            log.warn("Skipping roster reconciliation for room {}: could not list LiveKit participants", roomId, e);
            return;
        }

        List<UUID> speakers = stage.speakerIds(roomId);
        Set<UUID> activeSpeakerLeases = leases.activeSpeakerLeases(roomId, speakers);
        boolean stageChanged = false;
        for (UUID speakerId : speakers) {
            if (room.isHost(speakerId) || liveIds.contains(speakerId) || activeSpeakerLeases.contains(speakerId)) {
                continue;
            }
            if (stage.releaseSeatOnly(roomId, speakerId)) {
                stage.clearUserMuteStates(roomId, speakerId);
                stageChanged = true;
                log.info("Sweep evicted ghost speaker {} from room {}", speakerId, roomId);
            }
        }
        if (stageChanged) {
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, null);
        }

        // Self-heal missing host disconnect webhook.
        boolean hostProtected = leases.hasHostLease(roomId);
        if (!liveIds.contains(room.hostId()) && !hostProtected) {
            leases.createHostLeaseWithExpiry(roomId).ifPresent(expiresAt -> {
                log.info("Sweep started missing host grace lease for {} in room {}", room.hostId(), roomId);
                events.announceWithExpiry(roomId, RoomEventType.HOST_RECONNECTING, room.hostId(), expiresAt);
            });
            hostProtected = true;
        }

        for (UUID queuedId : stage.handQueueIds(roomId)) {
            if (!liveIds.contains(queuedId) && !activeSpeakerLeases.contains(queuedId) && stage.removeHandRaise(roomId, queuedId)) {
                events.announceStage(roomId, RoomEventType.HAND_LOWERED, queuedId);
            }
        }

        for (UUID invitedId : stage.pendingInviteUserIds(roomId)) {
            if (!liveIds.contains(invitedId) && stage.cancelInvite(roomId, invitedId)) {
                events.announceStage(roomId, RoomEventType.STAGE_INVITE_CANCELLED, invitedId);
            }
        }

        for (UUID presentId : presence.presentUserIds(roomId)) {
            if (liveIds.contains(presentId)) {
                continue;
            }
            if (room.isHost(presentId) && hostProtected) {
                continue;
            }
            if (leases.hasLease(roomId, presentId)) {
                continue;
            }
            presence.removeIfConfirmedOrExpired(roomId, presentId);
        }
    }
}
