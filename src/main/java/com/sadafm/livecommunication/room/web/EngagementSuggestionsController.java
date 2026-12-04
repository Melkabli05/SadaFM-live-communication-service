package com.sadafm.livecommunication.room.web;

import com.sadafm.livecommunication.room.dto.response.EngagementSuggestionsResponse;
import com.sadafm.livecommunication.room.service.RoomEngagementSuggestionsService;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Controller("/api/v1/voice-rooms/{roomId}/activity")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@RequiredArgsConstructor
class EngagementSuggestionsController {
    private final RoomEngagementSuggestionsService suggestions;

    @Get("/suggestions")
    EngagementSuggestionsResponse get(UUID roomId, @CurrentUser UUID userId, @QueryValue String language) {
        return suggestions.get(roomId, userId, language);
    }
}
