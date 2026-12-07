package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.dto.response.UserLivePresenceResponse;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.validation.Validated;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Validated
public interface RoomPresenceService {

    Set<UUID> bannedRoomIds(@NonNull UUID userId, @NonNull Collection<UUID> roomIds);

    UserLivePresenceResponse getUserPresence(@NonNull UUID userId);

    List<UserLivePresenceResponse> getBatchPresence(@NonNull Collection<UUID> userIds);
}
