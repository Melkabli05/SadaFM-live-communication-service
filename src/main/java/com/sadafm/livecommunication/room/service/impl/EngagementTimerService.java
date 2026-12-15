package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.EngagementRepository.ActionResult;
import com.sadafm.livecommunication.room.repository.EngagementRepository.Outcome;
import com.sadafm.livecommunication.room.repository.EngagementTimerQueue;
import com.sadafm.livecommunication.room.repository.EngagementTimerQueue.ClaimedTimer;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.EngagementProgressService;
import com.sadafm.livecommunication.shared.observability.BusinessMetrics;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class EngagementTimerService {

    private final EngagementRepository engagement;
    private final EngagementTimerQueue timers;
    private final VoiceRoomRepository rooms;
    private final EngagementUpdatePublisher updates;
    private final Clock clock;
    private final BusinessMetrics metrics;

    @EventListener
    void recoverActiveRooms(ServerStartupEvent event) {
        for (VoiceRoom room : rooms.findByStatus(VoiceRoomStatus.ACTIVE)) {
            try {
                Engagement.Snapshot snapshot = engagement.snapshot(room.id(), room.hostId());
                refresh(room.id(), room.hostId(), snapshot.activity());
                schedulePoll(room.id(), room.hostId(), snapshot.poll());
            } catch (RuntimeException e) {
                log.warn("Could not restore engagement timer for room {}", room.id(), e);
            }
        }
    }

    void refresh(UUID roomId, Engagement.Activity activity) {
        String hostId = engagement.hostId(roomId);
        if (hostId == null) {
            timers.remove(roomId);
            return;
        }
        refresh(roomId, UUID.fromString(hostId), activity);
    }

    void schedulePoll(UUID roomId, Engagement.Poll poll) {
        if (poll == null || poll.endsAt() == null) return;
        try {
            String hostId = engagement.hostId(roomId);
            if (hostId != null) schedulePoll(roomId, UUID.fromString(hostId), poll);
        } catch (RuntimeException e) {
            log.warn("Could not schedule poll deadline for room {}", roomId, e);
        }
    }

    private void schedulePoll(UUID roomId, UUID hostId, Engagement.Poll poll) {
        if (poll != null && poll.endsAt() != null && "OPEN".equals(poll.status())) {
            // Different polls have different identities, so a delayed schedule cannot replace the current one.
            timers.schedulePoll(roomId, poll.id(), poll.endsAt(), hostId);
        }
    }

    void cancel(UUID roomId) {
        timers.remove(roomId);
    }

    private void refresh(UUID roomId, UUID hostId, Engagement.Activity activity) {
        if (activity == null || activity.type() != Engagement.Mode.QUIZ_ROUND) {
            timers.remove(roomId);
        } else if (activity.quizReviewEndsAt() != null) {
            timers.schedule(roomId, activity.id(), "QUIZ_REVIEW", activity.quizReviewEndsAt(), hostId);
        } else if (activity.endsAt() != null) {
            timers.schedule(roomId, activity.id(), "QUIZ_REVEAL", activity.endsAt(), hostId);
        } else {
            timers.remove(roomId);
        }
    }

    @Scheduled(fixedDelay = "1s")
    void advanceDueRounds() {
        for (int i = 0; i < 20; i++) {
            ClaimedTimer timer = timers.claim(clock.millis());
            if (timer == null) return;
            try {
                if (timer.poll()) closeDuePoll(timer);
                else advance(timer);
                timers.acknowledge(timer, true);
            } catch (RuntimeException e) {
                timers.acknowledge(timer, false);
                log.warn("Could not advance engagement timer for room {}", timer.roomId(), e);
                return;
            }
        }
    }

    private void closeDuePoll(ClaimedTimer timer) {
        ActionResult<Engagement.Update> result = engagement.closeDuePoll(timer.roomId(), timer.hostId(),
                timer.activityId(), timer.deadline());
        if (result.outcome() == Outcome.OK) {
            updates.publish(timer.roomId(), RoomEventType.POLL_CLOSED, result.value());
        } else if (result.outcome() != Outcome.ROUND_CHANGED && result.outcome() != Outcome.ROOM_CLOSED
                && result.outcome() != Outcome.FORBIDDEN) {
            throw new IllegalStateException("Poll timer failed with " + result.outcome());
        }
    }

    private void advance(ClaimedTimer timer) {
        ActionResult<Engagement.Update> result = engagement.advanceTimer(timer.roomId(), timer.hostId(),
                timer.activityId(), timer.phase(), timer.deadline());
        if (result.outcome() == Outcome.OK) {
            Engagement.Update update = result.value();
            RoomEventType type = switch (timer.phase()) {
                case "QUIZ_REVEAL" -> RoomEventType.ACTIVITY_REVEALED;
                case "QUIZ_REVIEW" -> update.activity() == null
                        ? RoomEventType.ACTIVITY_CLEARED : RoomEventType.ACTIVITY_UPDATED;
                default -> throw new IllegalStateException("Unsupported engagement timer phase");
            };
            // The Lua timer guard (not yet revealed / chain empty) makes each of
            // these fire once per question / chain.
            if (timer.phase().equals("QUIZ_REVEAL")) {
                metrics.quizCompleted("question");
            } else if (timer.phase().equals("QUIZ_REVIEW") && update.activity() == null) {
                metrics.quizCompleted("chain");
            }
            updates.publish(timer.roomId(), type, update);
            refresh(timer.roomId(), timer.hostId(), update.activity());
            return;
        }
        if (result.outcome() == Outcome.ROOM_CLOSED) {
            timers.remove(timer.roomId());
            return;
        }
        if (result.outcome() == Outcome.ROUND_CHANGED) {
            publishCurrentSnapshot(timer);
            return;
        }
        if (result.outcome() == Outcome.NOT_DUE) {
            refresh(timer.roomId(), timer.hostId(), engagement.snapshot(timer.roomId(), timer.hostId()).activity());
            return;
        }
        throw new IllegalStateException("Engagement timer failed with " + result.outcome());
    }

    private void publishCurrentSnapshot(ClaimedTimer timer) {
        Engagement.Snapshot snapshot = engagement.snapshot(timer.roomId(), timer.hostId());
        Engagement.Update update = new Engagement.Update(snapshot.revision(), snapshot.serverNow(), snapshot.activity(),
                snapshot.poll(), snapshot.microMicEnabled(), null, snapshot.gamification(), null);
        Engagement.Activity activity = snapshot.activity();
        RoomEventType type = eventType(timer, activity);
        updates.publish(timer.roomId(), type, update);
        refresh(timer.roomId(), timer.hostId(), activity);
    }

    private static RoomEventType eventType(ClaimedTimer timer, Engagement.Activity activity) {
        if (activity == null) return RoomEventType.ACTIVITY_CLEARED;
        boolean quizWasRevealed = timer.phase().equals("QUIZ_REVEAL")
                && activity.type() == Engagement.Mode.QUIZ_ROUND
                && activity.id().equals(timer.activityId())
                && activity.quizReviewEndsAt() != null;
        return quizWasRevealed ? RoomEventType.ACTIVITY_REVEALED : RoomEventType.ACTIVITY_UPDATED;
    }
}
