package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.EngagementProgressService;
import com.sadafm.livecommunication.room.service.RoomEvents;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class EngagementUpdatePublisher {

    private final EngagementProgressService progress;
    private final EngagementRepository engagement;
    private final RoomEvents events;

    void publish(UUID roomId, RoomEventType type, Engagement.Update update) {
        List<Engagement.ProgressEvent> pending = update.progressEvents();
        if (pending != null && !pending.isEmpty()) {
            try {
                progress.record(pending);
                engagement.acknowledgeProgress(roomId, pending);
            } catch (RuntimeException e) {
                log.warn("Could not persist engagement progress for room {}", roomId, e);
            }
        }
        events.announceEngagement(roomId, type, update);
    }
}
