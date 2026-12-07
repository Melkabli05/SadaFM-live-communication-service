package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.room.domain.RoomMutationOutboxEntry;
import com.sadafm.livecommunication.room.domain.RoomMutationOperation;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.request.UpdateVoiceRoomRequest;
import com.sadafm.livecommunication.room.repository.RoomMutationOutboxRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.shared.config.ProblemType;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class RoomMutationService {

    private final VoiceRoomRepository rooms;
    private final RoomMutationOutboxRepository outbox;
    private final RoomAccessValidator access;
    private final RosterRepository roster;
    private final Clock clock;

    @Transactional
    public VoiceRoom updateSettings(UUID roomId, UUID requesterId, UpdateVoiceRoomRequest request) {
        VoiceRoom room = loadForUpdate(roomId);
        access.requireHost(room, requesterId, "update room settings");
        String title = request.title() == null ? null : RoomDetailsSanitizer.requiredTitle(request.title());
        String topic = RoomDetailsSanitizer.optionalTopic(request.topic());
        VoiceRoom updated = rooms.update(room.withSettings(title, topic, request.maxStageSeats()));
        outbox.save(RoomMutationOutboxEntry.pending(roomId, RoomMutationOperation.SETTINGS.name(), null, null,
                room.maxStageSeats(), clock.instant()));
        return updated;
    }

    @Transactional
    public void transferHost(UUID roomId, UUID currentHostId, UUID toUserId) {
        if (currentHostId.equals(toUserId)) {
            throw ProblemType.CANNOT_TRANSFER_HOST_TO_SELF.because("Choose a different participant to transfer the host role to");
        }

        VoiceRoom room = loadForUpdate(roomId);
        access.requireHost(room, currentHostId, "transfer host role");
        if (!roster.read(roomId).present().contains(toUserId)) {
            throw ProblemType.NOT_A_PARTICIPANT.because("User " + toUserId + " is not in this room");
        }

        rooms.update(room.withHost(toUserId));
        outbox.save(RoomMutationOutboxEntry.pending(roomId, RoomMutationOperation.TRANSFER.name(), currentHostId, toUserId,
                null, clock.instant()));
    }

    @Transactional
    public void handOverRoom(UUID roomId, UUID fromHostId, UUID toUserId) {
        VoiceRoom room = loadForUpdate(roomId);
        if (!room.isHost(fromHostId)) {
            return;
        }

        rooms.update(room.withHost(toUserId));
        outbox.save(RoomMutationOutboxEntry.pending(roomId, RoomMutationOperation.HANDOVER.name(), fromHostId, toUserId,
                null, clock.instant()));
    }

    private VoiceRoom loadForUpdate(UUID roomId) {
        return rooms.findByIdAndStatusForUpdate(roomId, VoiceRoomStatus.ACTIVE)
                .orElseThrow(() -> ProblemType.VOICE_ROOM_NOT_FOUND
                        .because("Voice room " + roomId + " does not exist or is closed"));
    }
}
