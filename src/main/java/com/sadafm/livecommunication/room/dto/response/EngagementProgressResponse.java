package com.sadafm.livecommunication.room.dto.response;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

@Serdeable
public record EngagementProgressResponse(
        int totalPoints,
        int wordSolvesCount,
        int wordFirstSolvesCount,
        int wordCurrentStreak,
        int wordBestStreak,
        int wordPointsTotal,
        @Nullable Double wordFastestSolveSec,
        int quizCorrectCount,
        int quizCurrentStreak,
        int quizBestStreak,
        int truthsSpottedCount,
        int truthsBluffWinsCount,
        int hotSeatTurnsCount,
        int activitiesParticipatedCount,
        int pollsVotedCount,
        int storyLinesCount,
        int activeDaysCount,
        int currentDayStreak,
        int longestDayStreak,
        long updatedAt,
        List<Badge> badges,
        Summary summary) {

    @Serdeable
    public record Badge(String id, String title, String description, String category,
                        String categoryLabel, String icon, boolean unlocked, int current,
                        int target, int progressPercent, String progressLabel) {}

    @Serdeable
    public record Summary(int unlockedCount, int totalCount, int wordSolvesCount,
                          int wordBestStreak, int wordCurrentStreak, int wordPointsTotal,
                          int quizCorrectCount, int quizBestStreak, int truthsSpottedCount,
                          int hotSeatTurnsCount, int activeDaysCount, int currentDayStreak,
                          int totalActionsCount) {}
}
