package com.sadafm.livecommunication.stage.service;

import com.sadafm.livecommunication.room.domain.RoomAuthority;

import java.util.UUID;
import java.util.function.Supplier;

public interface StageSeatSynchronizer {

    record SeatConfiguration(RoomAuthority authority, long joinedAt, long softExpiresAt) {}

    void configureSeat(UUID roomId, UUID userId, Supplier<SeatConfiguration> configuration);
}
