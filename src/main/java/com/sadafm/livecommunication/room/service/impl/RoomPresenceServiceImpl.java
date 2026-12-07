package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.dto.response.UserLivePresenceResponse;
import com.sadafm.livecommunication.room.integration.PresenceVisibilityClient;
import com.sadafm.livecommunication.room.service.RoomPresenceService;
import io.micronaut.http.client.exceptions.HttpClientException;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class RoomPresenceServiceImpl implements RoomPresenceService {

    private final PresenceRepository presence;
    private final ActiveRoomIndex activeRoomIndex;
    private final PresenceVisibilityClient visibility;

    @Override
    public Set<UUID> bannedRoomIds(UUID userId, Collection<UUID> roomIds) {
        return presence.findBannedRooms(userId, roomIds);
    }

    @Override
    public UserLivePresenceResponse getUserPresence(UUID userId) {
        UUID roomId = presence.findActiveRoomForUser(activeRoomIndex.findOpenRoomIds(), userId).orElse(null);
        return roomId != null && isVisible(List.of(userId)).contains(userId)
                ? new UserLivePresenceResponse(userId, true, roomId)
                : new UserLivePresenceResponse(userId, false, null);
    }

    @Override
    public List<UserLivePresenceResponse> getBatchPresence(Collection<UUID> userIds) {
        List<UUID> distinct = userIds.stream().distinct().toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        Map<UUID, UUID> active = presence.findActiveRoomsForUsers(activeRoomIndex.findOpenRoomIds(), distinct);
        Set<UUID> visible = isVisible(List.copyOf(active.keySet()));
        return distinct.stream()
                .map(id -> visible.contains(id)
                        ? new UserLivePresenceResponse(id, true, active.get(id))
                        : new UserLivePresenceResponse(id, false, null))
                .toList();
    }

    private Set<UUID> isVisible(List<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        try {
            return Set.copyOf(visibility.visibleUsers(userIds));
        } catch (HttpClientException e) {
            log.warn("Could not verify visibility for {} active users", userIds.size(), e);
            return Set.of();
        }
    }
}
