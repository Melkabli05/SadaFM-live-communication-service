package com.sadafm.livecommunication.room.service.impl;

import io.micronaut.cache.annotation.CacheInvalidate;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class RoomHostTransferService {

    private final RoomMutationService mutations;
    private final RoomMutationOutboxProcessor outbox;

    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    public void handOverRoom(UUID roomId, UUID fromHostId, UUID toUserId) {
        mutations.handOverRoom(roomId, fromHostId, toUserId);
        outbox.processRoom(roomId);
    }

    @CacheInvalidate(value = "room-metadata", parameters = "roomId")
    @CacheInvalidate(value = "room-feed", all = true)
    public void transferHost(UUID roomId, UUID currentHostId, UUID toUserId) {
        mutations.transferHost(roomId, currentHostId, toUserId);
        outbox.processRoom(roomId);
    }
}
