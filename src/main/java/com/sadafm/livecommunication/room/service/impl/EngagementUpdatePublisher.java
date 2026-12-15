package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.EngagementProgressService;
import com.sadafm.livecommunication.room.service.RoomEvents;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class EngagementUpdatePublisher {

    private final EngagementProgressService progress;
    private final EngagementRepository engagement;
    private final RoomEvents events;
    private final MeterRegistry meters;
    private final Clock clock;

    void publish(UUID roomId, RoomEventType type, Engagement.Update update) {
        List<Engagement.ProgressEvent> pending = update.progressEvents();
        if (pending != null && !pending.isEmpty()) {
            Timer.Sample persistence = Timer.start(meters);
            try {
                progress.record(pending);
                engagement.acknowledgeProgress(roomId, pending);
            } catch (RuntimeException e) {
                meters.counter("engagement.progress.persistence.failures").increment();
                log.warn("Could not persist engagement progress for room {}", roomId, e);
            } finally {
                persistence.stop(meters.timer("engagement.progress.persistence"));
            }
        }
        Timer.Sample handoff = Timer.start(meters);
        try {
            events.announceEngagement(roomId, type, update);
            long now = clock.millis();
            // The timestamp precedes Redis execution; poll updates can be coalesced after handoff.
            if (update.serverNow() > 0 && update.serverNow() <= now) {
                meters.timer("engagement.update.operation.to.handoff")
                        .record(now - update.serverNow(), TimeUnit.MILLISECONDS);
            }
        } catch (RuntimeException e) {
            meters.counter("engagement.update.handoff.failures").increment();
            throw e;
        } finally {
            handoff.stop(meters.timer("engagement.update.handoff"));
        }
    }
}
