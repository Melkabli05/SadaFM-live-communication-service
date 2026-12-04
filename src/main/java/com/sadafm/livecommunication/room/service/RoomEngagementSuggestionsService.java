package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse;

import java.util.UUID;

public interface RoomEngagementSuggestionsService {
    EngagementSuggestionsResponse get(UUID roomId, UUID userId, String language);
}
