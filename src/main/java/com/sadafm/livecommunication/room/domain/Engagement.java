package com.sadafm.livecommunication.room.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Engagement {
    private Engagement() {}

    public enum Mode { HOT_SEAT, TWO_TRUTHS, FINISH_SENTENCE, QUIZ_ROUND, WORD_CHALLENGE }
    public enum Choice { A, B }
    public enum SeatMode { STANDARD, MICRO_MIC }
    public enum ContentProvider { TATOEBA, WIKIPEDIA, OPEN_TRIVIA_DB }
    public enum StoryStatus { ACTIVE, COMPLETED }
    public enum StoryConsent { INCLUDE_NAME, ANONYMOUS, EXCLUDE }

    @Serdeable
    public record QuizChainProgress(int currentNumber, int totalCount, int remainingCount, String categoryLabel) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Activity(UUID id, Mode type, UUID authorId, long startedAt, @Nullable Long endsAt,
                           @Nullable Long quizReviewEndsAt,
                           @Nullable String prompt, @Nullable String flagAssetId,
                           @Nullable List<String> statements, @Nullable UUID speakerUserId,
                           @Nullable Integer turn, @Nullable Integer oddIndex, @Nullable String oddExplanation,
                           @Nullable List<Integer> counts,
                           @Nullable List<String> options, @Nullable Integer answerIndex,
                           @Nullable String explanation,
                           @Nullable String answerText, @Nullable QuizChainProgress quizChain,
                           @Nullable List<PlayerOutcome> outcomes, @Nullable List<StoryLine> storyLines,
                           @Nullable List<WordGuess> wordGuesses, @Nullable String wordMask,
                           @Nullable Integer revealedLettersCount, @Nullable Boolean canRevealWordHint,
                           @Nullable RoundSummary roundSummary,
                           @Nullable StorySummary storySummary,
                           @Nullable WordChainProgress wordChain,
                           @Nullable Boolean storyLineSubmitted,
                           @Nullable String difficulty, @Nullable String categoryLabel,
                           @Nullable String packLabel, @Nullable List<String> followUps,
                           @Nullable String vocabHint,
                           @Nullable StoryStatus status, @Nullable Long completedAt,
                           @Nullable Map<String, StoryConsent> storyConsents) {}

    @Serdeable
    public record WordChainProgress(int currentNumber, int totalCount, int remainingCount, String categoryLabel) {}

    @Serdeable
    public record PlayerOutcome(UUID userId, UUID activityId, Mode type, String role, boolean correct,
                                boolean bluffWin, int points, int totalPoints, int basePoints, int streakBonus,
                                int streak, int bestStreak,
                                int totalVotes, int correctCount, int wrongCount, int accuracyPercent,
                                @Nullable Integer rank, @Nullable Double elapsedSeconds) {}

    @Serdeable
    public record RoundSummary(int totalVotes, int correctCount, int wrongCount, int accuracyPercent) {}

    @Serdeable
    public record StorySummary(int lineCount, int targetBeats, int progressPercent, boolean goalReached,
                              int contributorCount, int totalPoints, @Nullable List<StoryContributor> contributors) {
        public StorySummary {
            contributors = contributors == null ? List.of() : contributors;
        }
    }

    @Serdeable
    public record StoryContributor(UUID userId, int lineCount, int twistCount, int points) {}

    @Serdeable
    public record StoryLine(UUID id, UUID userId, String author, String text, int points, boolean usedTwist,
                            long createdAt) {}

    @Serdeable
    public record WordGuess(UUID id, UUID userId, @Nullable String author, @Nullable String text, String result,
                            @Nullable Integer rank, @Nullable Integer points,
                            @Nullable Double elapsedSeconds, long createdAt) {}

    @Serdeable
    public record PlayerStats(UUID userId, int points, int quizPoints, int quizCorrectCount, int quizStreak,
                              int quizBestStreak, int truthsPoints, int truthsSpottedCount, int truthsStreak,
                              int truthsBluffWinsCount, int pollsVotedCount, int storyPoints, int storyLinesCount,
                              int hotSeatTurnsCount, int wordPoints, int wordSolvesCount,
                              int wordStreak, int wordBestStreak, @Nullable Double wordFastestSolveSec,
                              int quizRoundsPlayed, int truthsRoundsPlayed, int wordChallengesPlayed,
                              @Nullable Integer quizRank, @Nullable Integer wordRank,
                              @Nullable Integer truthsRank, @Nullable Integer storyRank) {}

    @Serdeable
    public record LeaderboardEntry(UUID userId, int rank, int points) {}

    @Serdeable
    public record Gamification(@Nullable List<PlayerStats> players, @Nullable List<LeaderboardEntry> leaderboard) {
        public Gamification {
            // Redis cjson renders an empty Lua table as an object, so the scripts omit empty lists.
            players = players == null ? List.of() : players;
            leaderboard = leaderboard == null ? List.of() : leaderboard;
        }

        public Gamification(List<PlayerStats> players) {
            this(players, List.of());
        }
    }

    @Serdeable
    public record ProgressEvent(String eventId, UUID userId, UUID activityId, String kind, boolean correct,
                                int points, @Nullable Double elapsedSeconds, @Nullable Integer rank, long createdAt) {}

    /**
     * Poll as broadcast to the room. {@code anonymous} defaults to true (the
     * historic behaviour: nobody sees who voted how); in named mode
     * ({@code anonymous == false}) {@code votersA}/{@code votersB} carry the
     * voter ids per option. When {@code hideResultsUntilClose} is set and the
     * poll is still open, the server masks the live counts to zero, sets
     * {@code resultsHidden} and withholds the voter lists until close, so no
     * client (including the voter and moderators) can read the running split.
     * {@code endsAt} is the optional server deadline (epoch millis); votes
     * after it are rejected by closing the poll. The boxed flags stay nullable
     * so polls opened before these fields existed still deserialize.
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Poll(UUID id, String question, String optionA, String optionB, String status, long countA, long countB,
                       @Nullable Boolean anonymous, @Nullable Boolean hideResultsUntilClose,
                       @Nullable Boolean resultsHidden, @Nullable Long endsAt,
                       @Nullable List<UUID> votersA, @Nullable List<UUID> votersB) {
        public Poll(UUID id, String question, String optionA, String optionB, String status, long countA, long countB) {
            this(id, question, optionA, optionB, status, countA, countB, true, false, false, null, null, null);
        }
    }

    @Serdeable
    public record Invite(UUID id, UUID inviterId, long expiresAt, @Nullable String note) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Update(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                         @Nullable Boolean microMicEnabled, @Nullable Invite invite,
                         @Nullable Gamification gamification, @Nullable List<ProgressEvent> progressEvents) {
        public Update(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                      @Nullable Boolean microMicEnabled, @Nullable Invite invite) {
            this(revision, serverNow, activity, poll, microMicEnabled, invite, null, null);
        }

        public Update(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                      @Nullable Boolean microMicEnabled, @Nullable Invite invite,
                      @Nullable Gamification gamification) {
            this(revision, serverNow, activity, poll, microMicEnabled, invite, gamification, null);
        }
    }

    @Serdeable
    public record Snapshot(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                           @Nullable Choice myPollVote, @Nullable Integer myGuess, boolean microMicEnabled,
                           @Nullable Gamification gamification) {
        public Snapshot(long revision, long serverNow, @Nullable Activity activity, @Nullable Poll poll,
                        @Nullable Choice myPollVote, @Nullable Integer myGuess, boolean microMicEnabled) {
            this(revision, serverNow, activity, poll, myPollVote, myGuess, microMicEnabled, null);
        }
    }

    @Serdeable
    public record SeatPass(long joinedAt, long softExpiresAt) {}
}
