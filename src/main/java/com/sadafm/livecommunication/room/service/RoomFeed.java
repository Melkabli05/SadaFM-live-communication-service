package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.dto.response.RoomFeedEvent;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.event.RoomAccessChanged;
import org.reactivestreams.Publisher;

import java.util.UUID;

/**
 * What happens to the list of open rooms, for every hallway that is watching. It travels over Redis pub/sub, so a hallway hears about
 * rooms handled by any instance. Best effort: a message sent while Redis is unreachable is lost, and the room is opened or closed all the same.
 */
public interface RoomFeed {
    String CHANNEL = "voiceroom.feed";
    String ACCESS_CHANNEL = "voiceroom.feed.access";

    /** What happens from the moment of subscribing, on any instance. */
    Publisher<RoomFeedEvent> changes();

    /** Viewer-specific changes. These must not be passed through to the public SSE feed. */
    Publisher<RoomAccessChanged> accessChanges();

    void accessChanged(UUID roomId, UUID viewerId);

    void opened(VoiceRoomResponse room);

    void updated(VoiceRoomResponse room);

    default void updatedAndWait(VoiceRoomResponse room) {
        updated(room);
    }

    void closed(UUID roomId);

    void stats(UUID roomId, RoomLiveStats live);
}
