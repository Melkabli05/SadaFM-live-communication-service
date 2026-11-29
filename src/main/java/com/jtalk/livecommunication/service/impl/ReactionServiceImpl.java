package com.sadafm.livecommunication.service.impl;

import com.sadafm.livecommunication.config.ProblemType;
import com.sadafm.livecommunication.domain.enums.Reaction;
import com.sadafm.livecommunication.service.ReactionService;
import com.sadafm.livecommunication.service.RoomAccessValidator;
import com.sadafm.livecommunication.service.VoiceRoomService;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class ReactionServiceImpl implements ReactionService {

    private final VoiceRoomService rooms;
    private final RoomAccessValidator access;
    private final ReactionThrottle throttle;
    private final RoomEvents events;

    @Override
    public void react(UUID roomId, UUID userId, Reaction reaction) {
        rooms.getRequiredActiveRoom(roomId);
        if (!throttle.allow(roomId, userId)) {
            throw ProblemType.REACTING_TOO_FAST.because("Wait a moment before reacting again");
        }
        access.requireInRoom(roomId, userId);
        events.reacted(roomId, userId, reaction);
    }
}
