package com.sadafm.livecommunication.dto.response;

import com.sadafm.livecommunication.domain.enums.ParticipantRole;
import com.sadafm.livecommunication.domain.model.RoomJoinSnapshot;
import io.micronaut.serde.annotation.Serdeable;

@Serdeable.Serializable
public record RoomSnapshotResponse(VoiceRoomResponse room, ParticipantRole role, RoomJoinSnapshot snapshot,
                                   boolean isModerator) {

    public RoomSnapshotResponse(VoiceRoomResponse room, ParticipantRole role, RoomJoinSnapshot snapshot) {
        this(room, role, snapshot, false);
    }
}
