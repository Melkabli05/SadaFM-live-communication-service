package com.sadafm.livecommunication.room.web;

import com.sadafm.livecommunication.room.dto.response.EngagementProgressResponse;
import com.sadafm.livecommunication.room.service.EngagementProgressService;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Controller("/api/v1/engagement-gamification")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@RequiredArgsConstructor
class EngagementProgressController {
    private final EngagementProgressService progress;

    @Get("/me")
    EngagementProgressResponse getMyProgress(@CurrentUser UUID userId) {
        return progress.get(userId);
    }
}
