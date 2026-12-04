package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.content.EngagementSuggestionCatalog;
import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.RoomEngagementSuggestionsService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class RoomEngagementSuggestionsServiceImpl implements RoomEngagementSuggestionsService {
    private final RoomAccessValidator access;
    private final EngagementRepository engagement;
    private final StageRepository stage;
    private final EngagementSuggestionCatalog catalog;

    @Override
    public EngagementSuggestionsResponse get(UUID roomId, UUID userId, String language) {
        if (language == null || !language.matches("[a-z]{2}")) {
            throw ProblemType.INVALID_INPUT.because("Language must be a two-letter code");
        }
        access.requireInRoom(roomId, userId);
        if (!userId.toString().equals(engagement.hostId(roomId)) && !stage.isModerator(roomId, userId)) {
            throw ProblemType.NOT_ROOM_MODERATOR.because("Only a room moderator can load prompt suggestions");
        }
        return catalog.forLanguage(language);
    }
}
