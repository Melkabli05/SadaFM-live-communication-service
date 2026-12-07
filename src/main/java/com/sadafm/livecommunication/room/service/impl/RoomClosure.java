package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.chat.repository.CommentRepository;
import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.presence.repository.LeaseRepository;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.event.VoiceRoomClosed;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.EngagementProgressService;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.stage.repository.PrunedTrackRepository;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.transaction.annotation.TransactionalEventListener;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

import java.util.UUID;
import java.util.concurrent.ExecutorService;

/**
 * Everything that follows a room being closed, after the database write has committed and off the request, so the host's answer waits for
 * none of it. The room is already closed in the source of truth; this only tidies up, and none of it is needed for that to hold: Redis keys
 * expire by themselves and LiveKit empties idle rooms. Each step is tried even if an earlier one failed.
 */
@Singleton
@Slf4j
class RoomClosure {

    private final ExecutorService background;
    private final RoomFeed feed;
    private final StageRepository stage;
    private final EngagementRepository engagement;
    private final EngagementTimerService engagementTimers;
    private final EngagementProgressService progress;
    private final PrunedTrackRepository prunedTracks;
    private final PresenceRepository presence;
    private final CommentRepository comments;
    private final LeaseRepository leases;
    private final LiveKitGateway gateway;

    RoomClosure(@Named(TaskExecutors.VIRTUAL) ExecutorService background, RoomFeed feed, StageRepository stage,
                EngagementRepository engagement,
                EngagementTimerService engagementTimers, EngagementProgressService progress, PrunedTrackRepository prunedTracks,
                PresenceRepository presence, CommentRepository comments,
                LeaseRepository leases, LiveKitGateway gateway) {
        this.background = background;
        this.feed = feed;
        this.stage = stage;
        this.engagement = engagement;
        this.engagementTimers = engagementTimers;
        this.progress = progress;
        this.prunedTracks = prunedTracks;
        this.presence = presence;
        this.comments = comments;
        this.leases = leases;
        this.gateway = gateway;
    }

    @TransactionalEventListener
    void onRoomClosed(VoiceRoomClosed event) {
        background.execute(() -> tidyUp(event.roomId()));
    }

    private void tidyUp(UUID roomId) {
        attempt(roomId, "publish the closed-room feed event", () -> feed.closed(roomId));
        attempt(roomId, "persist engagement progress", () -> progress.flushRoom(roomId));
        attempt(roomId, "clear engagement timer", () -> engagementTimers.cancel(roomId));
        attempt(roomId, "clear engagement state", () -> engagement.clear(roomId));
        attempt(roomId, "clear the stage", () -> stage.clear(roomId));
        attempt(roomId, "clear the pruned tracks", () -> prunedTracks.clear(roomId));
        attempt(roomId, "clear who is present", () -> presence.clear(roomId));
        attempt(roomId, "clear the chat", () -> comments.clear(roomId));
        attempt(roomId, "clear room leases", () -> leases.clearRoomLeases(roomId));
        attempt(roomId, "delete the media room", () -> gateway.deleteRoom(roomId));
    }

    private static void attempt(UUID roomId, String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            log.warn("Room {} is closed but could not {}", roomId, what, e);
        }
    }
}
