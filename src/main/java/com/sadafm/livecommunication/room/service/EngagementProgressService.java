package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.dto.response.EngagementProgressResponse;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.EngagementProgressRepository;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
public class EngagementProgressService {
    private static final List<BadgeDefinition> BADGES = List.of(
            new BadgeDefinition("first_word_solve", "First word", "Solve 1 word clue.", "word_clues", "Words", "spellcheck", "wordSolvesCount", 1),
            new BadgeDefinition("speed_solver", "First to solve", "Finish first in a word round.", "word_clues", "Words", "bolt", "wordFirstSolvesCount", 1),
            new BadgeDefinition("word_streak_3", "3 in a row", "Solve 3 word clues in a row.", "word_clues", "Words", "trending_up", "wordBestStreak", 3),
            new BadgeDefinition("lexicon_regular", "10 words solved", "Solve 10 word clues.", "word_clues", "Words", "menu_book", "wordSolvesCount", 10),
            new BadgeDefinition("quiz_streak_3", "Quiz streak", "Answer 3 quiz rounds right in a row.", "consistency", "Room", "quiz", "quizBestStreak", 3),
            new BadgeDefinition("truth_spotter_3", "Lie detector", "Spot 3 lies in Two Truths.", "consistency", "Room", "psychology", "truthsSpottedCount", 3),
            new BadgeDefinition("active_participant", "Room regular", "Join 3 room activities.", "consistency", "Room", "forum", "activitiesParticipatedCount", 3),
            new BadgeDefinition("poll_contributor", "Poll voter", "Vote in 5 room polls.", "consistency", "Room", "how_to_vote", "pollsVotedCount", 5),
            new BadgeDefinition("story_builder", "Story contributor", "Add 5 lines to room stories.", "consistency", "Room", "edit_note", "storyLinesCount", 5),
            new BadgeDefinition("consistent_days_3", "3 active days", "Participate on 3 different days.", "consistency", "Room", "calendar_month", "activeDaysCount", 3));

    private final EngagementProgressRepository repository;
    private final EngagementRepository rooms;
    private final Clock clock;

    public void record(List<Engagement.ProgressEvent> events) {
        Map<UUID, List<Engagement.ProgressEvent>> byUser = events.stream()
                .filter(event -> event.userId() != null)
                .collect(java.util.stream.Collectors.groupingBy(Engagement.ProgressEvent::userId));
        byUser.forEach(repository::apply);
    }

    public void flushRoom(UUID roomId) {
        List<Engagement.ProgressEvent> pending = rooms.pendingProgress(roomId);
        if (pending.isEmpty()) return;
        record(pending);
        rooms.acknowledgeProgress(roomId, pending);
    }

    public EngagementProgressResponse get(UUID userId) {
        Map<String, String> stored = repository.find(userId);
        int wordSolves = value(stored, "wordSolvesCount");
        int wordFirstSolves = value(stored, "wordFirstSolvesCount");
        int wordCurrentStreak = value(stored, "wordCurrentStreak");
        int wordBestStreak = value(stored, "wordBestStreak");
        int wordPoints = value(stored, "wordPointsTotal");
        int quizCorrect = value(stored, "quizCorrectCount");
        int quizCurrentStreak = value(stored, "quizCurrentStreak");
        int quizBestStreak = value(stored, "quizBestStreak");
        int truthsSpotted = value(stored, "truthsSpottedCount");
        int truthsBluffWins = value(stored, "truthsBluffWinsCount");
        int hotSeatTurns = value(stored, "hotSeatTurnsCount");
        int activities = value(stored, "activitiesParticipatedCount");
        int polls = value(stored, "pollsVotedCount");
        int stories = value(stored, "storyLinesCount");
        int activeDays = value(stored, "activeDaysCount");
        int currentDayStreak = currentDayStreak(stored);
        int longestDayStreak = value(stored, "longestDayStreak");
        int totalPoints = value(stored, "totalPoints");
        Double fastest = decimal(stored.get("wordFastestSolveSec"));
        List<EngagementProgressResponse.Badge> badges = BADGES.stream()
                .map(definition -> badge(definition, value(stored, definition.metric())))
                .toList();
        int unlocked = (int) badges.stream().filter(EngagementProgressResponse.Badge::unlocked).count();
        var summary = new EngagementProgressResponse.Summary(unlocked, badges.size(), wordSolves,
                wordBestStreak, wordCurrentStreak, wordPoints, quizCorrect, quizBestStreak,
                truthsSpotted, hotSeatTurns, activeDays, currentDayStreak,
                activities + polls + stories + hotSeatTurns);
        return new EngagementProgressResponse(totalPoints, wordSolves, wordFirstSolves,
                wordCurrentStreak, wordBestStreak, wordPoints, fastest, quizCorrect,
                quizCurrentStreak, quizBestStreak, truthsSpotted, truthsBluffWins,
                hotSeatTurns, activities, polls, stories, activeDays, currentDayStreak,
                longestDayStreak, valueLong(stored, "updatedAt"), badges, summary);
    }

    private int currentDayStreak(Map<String, String> stored) {
        long lastActiveDay = valueLong(stored, "lastActiveDay");
        long today = LocalDate.now(clock.withZone(ZoneOffset.UTC)).toEpochDay();
        return lastActiveDay >= today - 1 ? value(stored, "currentDayStreak") : 0;
    }

    private static EngagementProgressResponse.Badge badge(BadgeDefinition definition, int value) {
        int current = Math.min(definition.target(), Math.max(0, value));
        boolean unlocked = current >= definition.target();
        return new EngagementProgressResponse.Badge(definition.id(), definition.title(),
                definition.description(), definition.category(), definition.categoryLabel(),
                definition.icon(), unlocked, current, definition.target(),
                Math.min(100, Math.round(current * 100f / definition.target())),
                unlocked ? "Earned" : current + "/" + definition.target());
    }

    private static int value(Map<String, String> stored, String field) {
        return (int) Math.min(Integer.MAX_VALUE, valueLong(stored, field));
    }

    private static long valueLong(Map<String, String> stored, String field) {
        try {
            return Long.parseLong(stored.getOrDefault(field, "0"));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static Double decimal(String value) {
        try {
            return value == null ? null : Double.parseDouble(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private record BadgeDefinition(String id, String title, String description, String category,
                                   String categoryLabel, String icon, String metric, int target) {}
}
