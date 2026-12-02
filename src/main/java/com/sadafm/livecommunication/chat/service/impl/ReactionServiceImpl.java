package com.sadafm.livecommunication.chat.service.impl;

import com.sadafm.livecommunication.chat.domain.Reaction;
import com.sadafm.livecommunication.chat.service.ReactionService;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.shared.config.ProblemType;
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
