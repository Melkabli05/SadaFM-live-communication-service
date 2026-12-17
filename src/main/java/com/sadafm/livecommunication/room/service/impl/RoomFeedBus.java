package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.dto.response.RoomFeedEvent;
import com.sadafm.livecommunication.room.event.RoomAccessChanged;
import com.sadafm.livecommunication.room.service.RoomFeed;
import io.micronaut.configuration.lettuce.pubsub.annotation.MessageChannel;
import io.micronaut.configuration.lettuce.pubsub.annotation.RedisPubSubClient;

import java.util.concurrent.CompletionStage;

/**
 * Publishes to the Redis channel every instance listens on; Micronaut writes the implementation and encodes the event as JSON. It does not
 * wait for Redis: the answer (how many instances received it) comes later, and messages sent together share a round trip.
 */
@RedisPubSubClient
interface RoomFeedBus {

    @MessageChannel(RoomFeed.CHANNEL)
    CompletionStage<Long> publish(RoomFeedEvent event);

    @MessageChannel(RoomFeed.ACCESS_CHANNEL)
    CompletionStage<Long> publishAccessChange(RoomAccessChanged event);
}
