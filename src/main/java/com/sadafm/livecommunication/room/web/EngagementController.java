package com.sadafm.livecommunication.room.web;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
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

@Controller("/api/v1/voice-rooms/{roomId}/activity")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@Validated
@RequiredArgsConstructor
class EngagementController {
    private final EngagementService engagement;

    @Post
    Engagement.Update start(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Start request) {
        return engagement.start(roomId, userId, request);
    }

    @Post("/reveal")
    Engagement.Update reveal(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Round request) {
        return engagement.reveal(roomId, userId, request);
    }

    @Post("/next-turn")
    Engagement.Update next(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Round request) {
        return engagement.nextTurn(roomId, userId, request);
    }

    @Post("/word-chain/next")
    Engagement.Update advanceWordChain(UUID roomId, @CurrentUser UUID userId,
                                       @Body @Valid EngagementRequests.QuizChainAction request) {
        return engagement.advanceWordChain(roomId, userId, request);
    }

    @Post("/word-chain/stop")
    Engagement.Update stopWordChain(UUID roomId, @CurrentUser UUID userId,
                                    @Body @Valid EngagementRequests.QuizChainAction request) {
        return engagement.stopWordChain(roomId, userId, request);
    }

    @Post("/statements")
    Engagement.Update submit(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Statements request) {
        return engagement.submit(roomId, userId, request);
    }

    @Post("/guess")
    Engagement.Update guess(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Guess request) {
        return engagement.guess(roomId, userId, request);
    }

    @Post("/word-hint")
    Engagement.Update revealWordHint(UUID roomId, @CurrentUser UUID userId,
                                     @Body @Valid EngagementRequests.QuizChainAction request) {
        return engagement.revealWordHint(roomId, userId, request.id());
    }

    @Post("/word-guess")
    Engagement.Update recordWordGuess(UUID roomId, @CurrentUser UUID userId,
                                      @Body @Valid EngagementRequests.WordGuess request) {
        return engagement.recordWordGuess(roomId, userId, request);
    }

    @Post("/story-line")
    Engagement.Update recordStoryLine(UUID roomId, @CurrentUser UUID userId,
                                      @Body @Valid EngagementRequests.StoryLine request) {
        return engagement.recordStoryLine(roomId, userId, request.text());
    }

    @Post("/complete")
    Engagement.Update completeStory(UUID roomId, @CurrentUser UUID userId,
                                    @Body @Valid EngagementRequests.CompleteStory request) {
        return engagement.completeStory(roomId, userId, request.id());
    }

    @Post("/story-consent")
    Engagement.Update storyConsent(UUID roomId, @CurrentUser UUID userId,
                                   @Body @Valid EngagementRequests.StoryConsentRequest request) {
        return engagement.recordStoryConsent(roomId, userId, request.id(), request.consent());
    }

    @Delete
    @Status(HttpStatus.NO_CONTENT)
    void clear(UUID roomId, @CurrentUser UUID userId) {
        engagement.clear(roomId, userId);
    }

    @Post("/poll")
    Engagement.Update openPoll(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.OpenPoll request) {
        return engagement.openPoll(roomId, userId, request);
    }

    @Post("/poll/vote")
    Engagement.Update vote(UUID roomId, @CurrentUser UUID userId, @Body @Valid EngagementRequests.Vote request) {
        return engagement.vote(roomId, userId, request);
    }

    @Delete("/poll")
    Engagement.Update closePoll(UUID roomId, @CurrentUser UUID userId, @Body EngagementRequests.Round request) {
        return engagement.closePoll(roomId, userId, request);
    }
}
