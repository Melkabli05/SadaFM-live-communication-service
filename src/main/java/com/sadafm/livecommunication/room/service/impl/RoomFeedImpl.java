package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.dto.response.RoomFeedEvent;
import com.sadafm.livecommunication.room.event.RoomAccessChanged;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.service.RoomFeed;
import io.micronaut.messaging.annotation.MessageBody;
import io.micronaut.configuration.lettuce.pubsub.annotation.MessageChannel;
import io.micronaut.configuration.lettuce.pubsub.annotation.RedisListener;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Everything goes through Redis, this instance's own events included: one path and one order, whichever instance an event came from.
 */
@RedisListener
@Slf4j
@RequiredArgsConstructor
class RoomFeedImpl implements RoomFeed {

    private final RoomFeedBus bus;
    private final SpeakerProfileExpander speakerExpander;
    private final Sinks.Many<RoomFeedEvent> heard = Sinks.many().multicast().directBestEffort();
    private final Sinks.Many<RoomAccessChanged> access = Sinks.many().multicast().directBestEffort();

    @MessageChannel(RoomFeed.CHANNEL)
    void receive(@MessageBody RoomFeedEvent event) {
        heard.emitNext(event, Sinks.EmitFailureHandler.busyLooping(Duration.ofMillis(100)));
    }

    @Override
    public Publisher<RoomFeedEvent> changes() {
        return heard.asFlux();
    }

    @MessageChannel(RoomFeed.ACCESS_CHANNEL)
    void receiveAccessChange(@MessageBody RoomAccessChanged event) {
        access.emitNext(event, Sinks.EmitFailureHandler.busyLooping(Duration.ofMillis(100)));
    }

    @Override
    public Publisher<RoomAccessChanged> accessChanges() {
        return access.asFlux();
    }

    @Override
    public void accessChanged(UUID roomId, UUID viewerId) {
        try {
            bus.publishAccessChange(new RoomAccessChanged(roomId, viewerId)).exceptionally(e -> {
                log.warn("Could not invalidate room availability", e);
                return 0L;
            });
        } catch (RuntimeException e) {
            // Availability will reconcile; publishing a hint must not interrupt a kick.
            log.warn("Could not invalidate room availability", e);
        }
    }

    @Override
    public void opened(VoiceRoomResponse room) {
        publish(RoomFeedEvent.opened(hasWatchers() ? speakerExpander.expand(room) : room));
    }

    @Override
    public void updated(VoiceRoomResponse room) {
        publish(RoomFeedEvent.updated(hasWatchers() ? speakerExpander.expand(room) : room));
    }

    @Override
    public void updatedAndWait(VoiceRoomResponse room) {
        bus.publish(RoomFeedEvent.updated(hasWatchers() ? speakerExpander.expand(room) : room))
                .toCompletableFuture().join();
    }

    @Override
    public void closed(UUID roomId) {
        publish(RoomFeedEvent.closed(roomId));
    }

    @Override
    public void stats(UUID roomId, RoomLiveStats live) {
        List<RoomSpeakerSummary> profiles = hasWatchers() ? speakerExpander.summariesFor(live.speakers()) : null;
        publish(RoomFeedEvent.stats(roomId, live, profiles));
    }

    private boolean hasWatchers() {
        return heard.currentSubscriberCount() > 0;
    }

    private void publish(RoomFeedEvent event) {
        bus.publish(event).exceptionally(e -> {
            log.warn("Could not tell the hallways about {}", event.type(), e);
            return 0L;
        });
    }
}
