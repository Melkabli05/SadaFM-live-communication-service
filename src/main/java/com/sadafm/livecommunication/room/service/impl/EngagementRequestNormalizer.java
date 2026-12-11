package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Singleton
class EngagementRequestNormalizer {
    EngagementRequests.Start normalize(EngagementRequests.Start request) {
        if (request.quizPackSelection() != null) {
            throw ProblemType.INVALID_INPUT.because("Quiz pack selection must be resolved before normalization");
        }

        String prompt = TextSanitizer.cleanSingleLineWithinLimit(request.prompt(), 200);
        String stem = TextSanitizer.cleanSingleLineWithinLimit(request.stem(), 160);
        List<String> statements = clean(request.statements(), 140);
        List<String> options = clean(request.options(), 160);
        String answerText = TextSanitizer.cleanSingleLineWithinLimit(request.answerText(), 120);
        String oddExplanation = TextSanitizer.cleanSingleLineWithinLimit(request.oddExplanation(), 240);
        String explanation = TextSanitizer.cleanSingleLineWithinLimit(request.explanation(), 240);
        String difficulty = request.difficulty();
        String categoryLabel = TextSanitizer.cleanSingleLineWithinLimit(request.categoryLabel(), 80);
        String packLabel = TextSanitizer.cleanSingleLineWithinLimit(request.packLabel(), 80);
        List<String> followUps = cleanFollowUps(request.followUps());
        String vocabHint = TextSanitizer.cleanSingleLineWithinLimit(request.vocabHint(), 240);
        boolean hotSeatMetadata = difficulty != null || request.categoryLabel() != null
                || request.packLabel() != null || request.followUps() != null || request.vocabHint() != null;
        if (hotSeatMetadata && request.type() != Engagement.Mode.HOT_SEAT) {
            throw ProblemType.INVALID_INPUT.because("Prompt details are only available for hot seat");
        }
        if (difficulty != null && !difficulty.equals("easy") && !difficulty.equals("medium")
                && !difficulty.equals("hard")) {
            throw ProblemType.INVALID_INPUT.because("Hot seat difficulty is invalid");
        }

        if (request.type() == Engagement.Mode.HOT_SEAT && prompt == null) {
            throw ProblemType.INVALID_INPUT.because("Hot seat prompt is required");
        }
        if (request.type() == Engagement.Mode.FINISH_SENTENCE && stem == null) {
            throw ProblemType.INVALID_INPUT.because("Sentence stem is required");
        }
        if (request.type() == Engagement.Mode.TWO_TRUTHS && (request.statements() == null) != (request.oddIndex() == null)) {
            throw ProblemType.INVALID_INPUT.because("Statements and odd index must be sent together");
        }
        if (request.type() != Engagement.Mode.TWO_TRUTHS
                && (request.statements() != null || request.oddIndex() != null || request.oddExplanation() != null)) {
            throw ProblemType.INVALID_INPUT.because("Statements and odd index are only available for Two truths");
        }
        if (request.type() == Engagement.Mode.TWO_TRUTHS && statements != null
                && statements.stream().anyMatch(Objects::isNull)) {
            throw ProblemType.INVALID_INPUT.because("Each statement must contain 1 to 140 visible characters");
        }
        if (request.type() == Engagement.Mode.QUIZ_ROUND) {
            if (prompt == null || options == null || options.size() < 2 || options.size() > 4
                    || options.stream().anyMatch(Objects::isNull) || request.answerIndex() == null
                    || request.answerIndex() < 0 || request.answerIndex() >= options.size()
                    || !distinct(options)) {
                throw ProblemType.INVALID_INPUT.because("A quiz needs a question, distinct options, and a valid answer");
            }
        } else if (request.options() != null || request.answerIndex() != null
                || request.explanation() != null) {
            throw ProblemType.INVALID_INPUT.because("Answer options are only available for quiz rounds");
        }
        if (request.quizChain() != null && request.type() != Engagement.Mode.QUIZ_ROUND) {
            throw ProblemType.INVALID_INPUT.because("Quiz chains are only available for quiz rounds");
        }
        if (request.wordChain() != null && request.type() != Engagement.Mode.WORD_CHALLENGE) {
            throw ProblemType.INVALID_INPUT.because("Word chains are only available for word clues");
        }
        if (request.type() == Engagement.Mode.WORD_CHALLENGE) {
            if (prompt == null || answerText == null) {
                throw ProblemType.INVALID_INPUT.because("A word challenge needs a clue and an answer");
            }
        } else if (request.answerText() != null) {
            throw ProblemType.INVALID_INPUT.because("An answer text is only available for word challenges");
        }
        if (request.type() == Engagement.Mode.TWO_TRUTHS && request.source() != null) {
            throw ProblemType.INVALID_INPUT.because("Two Truths does not accept this option");
        }
        if (request.flagAssetId() != null && request.type() != Engagement.Mode.QUIZ_ROUND) {
            throw ProblemType.INVALID_INPUT.because("Flag images are only available for quiz rounds");
        }

        return new EngagementRequests.Start(request.type(), prompt, stem, request.speakerUserId(),
                request.durationSeconds(), statements, request.oddIndex(), oddExplanation, options,
                request.answerIndex(), explanation, answerText, sanitizeQuizChain(request.quizChain()),
                sanitizeWordChain(request.wordChain()), request.source(), sanitizeFlagAssetId(request.flagAssetId()),
                null, difficulty, categoryLabel, packLabel, followUps, vocabHint);
    }

    private static List<String> cleanFollowUps(List<String> values) {
        if (values == null) return null;
        if (values.size() > 4) {
            throw ProblemType.INVALID_INPUT.because("Hot seat follow-ups are limited to 4");
        }
        List<String> cleaned = clean(values, 240).stream().filter(Objects::nonNull).toList();
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static List<String> clean(List<String> values, int limit) {
        return values == null ? null : values.stream()
                .map(value -> TextSanitizer.cleanSingleLineWithinLimit(value, limit))
                .toList();
    }

    private static EngagementRequests.QuizChain sanitizeQuizChain(EngagementRequests.QuizChain request) {
        if (request == null) return null;
        String categoryLabel = TextSanitizer.cleanSingleLineWithinLimit(request.categoryLabel(), 80);
        if (categoryLabel == null || request.items() == null || request.items().isEmpty()
                || request.items().size() > EngagementRequests.MAX_QUIZ_CHAIN_QUEUE_ITEMS) {
            throw ProblemType.INVALID_INPUT.because("Quiz chain details are invalid");
        }
        return new EngagementRequests.QuizChain(categoryLabel,
                request.items().stream().map(EngagementRequestNormalizer::sanitizeQuizItem).toList());
    }

    private static EngagementRequests.QuizItem sanitizeQuizItem(EngagementRequests.QuizItem item) {
        if (item == null || item.options() == null) {
            throw ProblemType.INVALID_INPUT.because("Quiz chain contains an invalid question");
        }
        String prompt = TextSanitizer.cleanSingleLineWithinLimit(item.prompt(), 200);
        List<String> options = clean(item.options(), 160);
        if (prompt == null || options.size() < 2 || options.size() > 4
                || options.stream().anyMatch(Objects::isNull) || item.answerIndex() == null
                || item.answerIndex() < 0 || item.answerIndex() >= options.size() || !distinct(options)) {
            throw ProblemType.INVALID_INPUT.because("Quiz chain contains an invalid question");
        }
        return new EngagementRequests.QuizItem(prompt, options, item.answerIndex(),
                sanitizeFlagAssetId(item.flagAssetId()),
                TextSanitizer.cleanSingleLineWithinLimit(item.explanation(), 240));
    }

    private static EngagementRequests.WordChain sanitizeWordChain(EngagementRequests.WordChain request) {
        if (request == null) return null;
        String categoryLabel = TextSanitizer.cleanSingleLineWithinLimit(request.categoryLabel(), 80);
        if (categoryLabel == null || request.items() == null || request.items().isEmpty() || request.items().size() > 9) {
            throw ProblemType.INVALID_INPUT.because("Word chain details are invalid");
        }
        return new EngagementRequests.WordChain(categoryLabel,
                request.items().stream().map(EngagementRequestNormalizer::sanitizeWordItem).toList());
    }

    private static EngagementRequests.WordItem sanitizeWordItem(EngagementRequests.WordItem item) {
        if (item == null) throw ProblemType.INVALID_INPUT.because("Word chain contains an invalid clue");
        String prompt = TextSanitizer.cleanSingleLineWithinLimit(item.prompt(), 200);
        String answer = TextSanitizer.cleanSingleLineWithinLimit(item.answerText(), 120);
        if (prompt == null || answer == null) {
            throw ProblemType.INVALID_INPUT.because("Word chain contains an invalid clue");
        }
        return new EngagementRequests.WordItem(prompt, answer);
    }

    private static String sanitizeFlagAssetId(String value) {
        if (value == null) return null;
        if (!value.matches("flag-(00[1-9]|0[1-9][0-9]|100)")) {
            throw ProblemType.INVALID_INPUT.because("Quiz flag image is invalid");
        }
        return value;
    }

    private static boolean distinct(List<String> values) {
        return values.stream().map(value -> value.strip().toLowerCase(Locale.ROOT)).distinct().count() == values.size();
    }
}
