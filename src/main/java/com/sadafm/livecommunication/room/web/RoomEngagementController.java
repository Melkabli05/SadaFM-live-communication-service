package com.sadafm.livecommunication.room.web;

import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.stage.dto.request.QueueJoinRequest;
import io.micronaut.core.annotation.Nullable;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.validation.Validated;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Controller("/api/v1/voice-rooms/{roomId}/stage")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@Validated
@RequiredArgsConstructor
class RoomEngagementController {
    private final EngagementService engagement;

    @Post("/micro-mic")
    @Status(HttpStatus.NO_CONTENT)
    void toggle(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Toggle request) {
        engagement.toggleMicroMic(roomId, userId, request.enabled());
    }

    @Post("/micro-mic/join")
    @Status(HttpStatus.NO_CONTENT)
    void join(UUID roomId, @CurrentUser UUID userId, @Body @Nullable @Valid QueueJoinRequest request) {
        engagement.joinMicroMic(roomId, userId, request);
    }

    @Post("/micro-mic/extend/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void extend(UUID roomId, @PathVariable UUID targetUserId, @CurrentUser UUID userId) {
        engagement.extendMicroMic(roomId, userId, targetUserId);
    }

    @Post("/invite/respond")
    @Status(HttpStatus.NO_CONTENT)
    void respond(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Answer request) {
        engagement.respondToInvite(roomId, userId, request);
    }
}
