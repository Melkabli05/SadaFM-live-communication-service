package com.sadafm.livecommunication.room.dto.response;

import com.sadafm.livecommunication.room.domain.RoomFeedEventType;
import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

/**
 * One message of the room feed. Which fields are set depends on the type: {@code rooms} for {@code SNAPSHOT}, {@code room} for
 * {@code ROOM_OPENED} and {@code ROOM_UPDATED}, {@code live} for {@code ROOM_STATS}, and {@code engagement} for {@code ROOM_ENGAGEMENT}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Serdeable
public record RoomFeedEvent(RoomFeedEventType type, @Nullable UUID roomId, @Nullable VoiceRoomResponse room,
                            @Nullable List<VoiceRoomResponse> rooms, @Nullable RoomLiveStats live,
                            @Nullable List<RoomSpeakerSummary> speakerProfiles,
                            @Nullable RoomDirectoryEngagement engagement) {

    public RoomFeedEvent(RoomFeedEventType type, @Nullable UUID roomId, @Nullable VoiceRoomResponse room,
                         @Nullable List<VoiceRoomResponse> rooms, @Nullable RoomLiveStats live,
                         @Nullable List<RoomSpeakerSummary> speakerProfiles) {
        this(type, roomId, room, rooms, live, speakerProfiles, null);
    }

    public static RoomFeedEvent snapshot(List<VoiceRoomResponse> rooms) {
        return new RoomFeedEvent(RoomFeedEventType.SNAPSHOT, null, null, rooms, null, null);
    }

    public static RoomFeedEvent opened(VoiceRoomResponse room) {
        return new RoomFeedEvent(RoomFeedEventType.ROOM_OPENED, room.id(), room, null, null, null);
    }

    public static RoomFeedEvent updated(VoiceRoomResponse room) {
        return new RoomFeedEvent(RoomFeedEventType.ROOM_UPDATED, room.id(), room, null, null, null);
    }

    public static RoomFeedEvent closed(UUID roomId) {
        return new RoomFeedEvent(RoomFeedEventType.ROOM_CLOSED, roomId, null, null, null, null);
    }

    public static RoomFeedEvent stats(UUID roomId, RoomLiveStats live, @Nullable List<RoomSpeakerSummary> speakerProfiles) {
        return new RoomFeedEvent(RoomFeedEventType.ROOM_STATS, roomId, null, null, live, speakerProfiles);
    }
}
