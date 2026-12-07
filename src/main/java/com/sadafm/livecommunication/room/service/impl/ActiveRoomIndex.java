package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import io.micronaut.cache.annotation.Cacheable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class ActiveRoomIndex {

    private final VoiceRoomRepository rooms;

    @Cacheable(value = "active-room-ids", atomic = true)
    List<UUID> findOpenRoomIds() {
        return rooms.findIdByStatus(VoiceRoomStatus.ACTIVE);
    }
}
