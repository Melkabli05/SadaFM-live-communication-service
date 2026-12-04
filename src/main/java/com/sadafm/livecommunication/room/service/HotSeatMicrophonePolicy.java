package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.domain.Engagement;

import java.util.UUID;

public interface HotSeatMicrophonePolicy {
    boolean canPublish(UUID roomId, UUID userId, UUID hostId, boolean onStage, boolean hostMuted);

    boolean isTurnAllowed(UUID roomId, UUID userId, UUID hostId);

    void synchronize(UUID roomId, UUID hostId, Engagement.Activity activity);
}
