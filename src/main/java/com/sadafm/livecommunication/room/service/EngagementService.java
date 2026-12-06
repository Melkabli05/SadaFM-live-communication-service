package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import io.micronaut.core.annotation.NonNull;

import java.util.UUID;

public interface EngagementService {
    Engagement.Update start(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Start request);
    Engagement.Update reveal(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Round request);
    Engagement.Update nextTurn(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Round request);
    Engagement.Update advanceQuizChain(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.QuizChainAction request);
    Engagement.Update stopQuizChain(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.QuizChainAction request);
    Engagement.Update advanceWordChain(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.QuizChainAction request);
    Engagement.Update stopWordChain(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.QuizChainAction request);
    Engagement.Update recordStoryLine(@NonNull UUID roomId, @NonNull UUID userId, @NonNull String text);
    Engagement.Update recordWordGuess(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.WordGuess request);
    Engagement.Update revealWordHint(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID activityId);
    Engagement.Update submit(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Statements request);
    Engagement.Update guess(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Guess request);
    void clear(@NonNull UUID roomId, @NonNull UUID userId);
    Engagement.Update openPoll(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.OpenPoll request);
    Engagement.Update vote(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Vote request);
    Engagement.Update closePoll(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Round request);
    Engagement.Update toggleMicroMic(@NonNull UUID roomId, @NonNull UUID userId, boolean enabled);
    void invite(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID targetUserId, @NonNull EngagementRequests.Note request);
    void respondToInvite(@NonNull UUID roomId, @NonNull UUID userId, @NonNull EngagementRequests.Answer request);
    void joinMicroMic(@NonNull UUID roomId, @NonNull UUID userId);
    void promoteMicroMic(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID targetUserId);
    void extendMicroMic(@NonNull UUID roomId, @NonNull UUID userId, @NonNull UUID targetUserId);
}
