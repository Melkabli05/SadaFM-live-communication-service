package com.sadafm.livecommunication.room.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

/** Complete membership for the requested IDs only. Unavailable deliberately includes removed/hidden rooms. */
@Serdeable.Serializable
public record RoomAvailabilityResponse(String type, List<UUID> roomIds,
                                       @JsonInclude(JsonInclude.Include.ALWAYS) List<UUID> availableRoomIds) {
    public static RoomAvailabilityResponse snapshot(List<UUID> roomIds, List<UUID> availableRoomIds) {
        return new RoomAvailabilityResponse("ROOM_AVAILABILITY", roomIds, availableRoomIds);
    }
}
