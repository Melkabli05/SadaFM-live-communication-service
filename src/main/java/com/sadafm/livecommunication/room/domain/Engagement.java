package com.sadafm.livecommunication.room.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

public final class Engagement {
    private Engagement() {}

    public enum Mode { HOT_SEAT, TWO_TRUTHS, FINISH_SENTENCE, QUIZ_ROUND, WORD_CHALLENGE }
    public enum Choice { A, B }
    public enum SeatMode { STANDARD, MICRO_MIC }
    public enum ContentProvider { TATOEBA, WIKIPEDIA, OPEN_TRIVIA_DB }

    @Serdeable
    public record QuizChainProgress(int currentNumber, int totalCount, int remainingCount, String categoryLabel) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Activity(UUID id, Mode type, UUID authorId, long startedAt, @Nullable Long endsAt,
                           @Nullable String prompt, @Nullable List<String> statements, @Nullable UUID speakerUserId,
                           @Nullable Integer turn, @Nullable Integer oddIndex, @Nullable List<Integer> counts,
                           @Nullable List<String> options, @Nullable Integer answerIndex,
                           @Nullable String answerText, @Nullable QuizChainProgress quizChain) {}

    @Serdeable
    public record Poll(UUID id, String question, String optionA, String optionB, String status, long countA, long countB) {}

    @Serdeable
    public record Invite(UUID id, UUID inviterId, long expiresAt, @Nullable String note) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Update(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                         @Nullable Boolean microMicEnabled, @Nullable Invite invite) {}

    @Serdeable
    public record Snapshot(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                           @Nullable Choice myPollVote, @Nullable Integer myGuess, boolean microMicEnabled) {}

    @Serdeable
    public record SeatPass(long joinedAt, long softExpiresAt) {}
}
