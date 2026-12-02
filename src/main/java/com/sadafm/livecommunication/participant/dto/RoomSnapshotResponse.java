package com.sadafm.livecommunication.participant.dto;

import com.sadafm.livecommunication.participant.domain.ParticipantRole;
import com.sadafm.livecommunication.participant.domain.RoomJoinSnapshot;
import com.sadafm.livecommunication.room.dto.VoiceRoomResponse;
import io.micronaut.serde.annotation.Serdeable;

@Serdeable.Serializable
public record RoomSnapshotResponse(VoiceRoomResponse room, ParticipantRole role, RoomJoinSnapshot snapshot,
                                   boolean isModerator) {

    public RoomSnapshotResponse(VoiceRoomResponse room, ParticipantRole role, RoomJoinSnapshot snapshot) {
        this(room, role, snapshot, false);
    }
}
