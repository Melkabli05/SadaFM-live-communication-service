package com.sadafm.livecommunication.room.dto.request;

import com.sadafm.livecommunication.room.domain.Engagement.*;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;
import java.util.UUID;

public final class EngagementRequests {
    public static final int MAX_QUIZ_CHAIN_ROUNDS = 20;
    public static final int MAX_QUIZ_CHAIN_QUEUE_ITEMS = MAX_QUIZ_CHAIN_ROUNDS - 1;

    private EngagementRequests() {}

    @Serdeable public record QuizPackSelection(@NotBlank @Size(max=60) String packId,
            @NotNull @Size(min=1,max=MAX_QUIZ_CHAIN_ROUNDS) List<@NotBlank @Size(max=80) String> questionIds) {}

    @Serdeable public record Start(@NotNull Mode type, @Nullable @Size(max=200) String prompt,
            @Nullable @Size(max=160) String stem, @Nullable UUID speakerUserId,
            @Nullable @Min(15) @Max(300) Integer durationSeconds,
            @Nullable @Size(min=3,max=3) List<@NotBlank @Size(max=140) String> statements,
            @Nullable @Min(0) @Max(2) Integer oddIndex, @Nullable @Size(max=240) String oddExplanation,
            @Nullable @Size(min=2,max=4) List<@NotBlank @Size(max=160) String> options,
            @Nullable @Min(0) @Max(3) Integer answerIndex, @Nullable @Size(max=240) String explanation,
            @Nullable @Size(max=120) String answerText,
            @Nullable @Valid QuizChain quizChain,
            @Nullable @Valid WordChain wordChain,
            @Nullable @Valid SourceReference source,
            @Nullable @Pattern(regexp="flag-(00[1-9]|0[1-9][0-9]|100)") String flagAssetId,
            @Nullable @Valid QuizPackSelection quizPackSelection,
            @Nullable @Pattern(regexp="easy|medium|hard") String difficulty,
            @Nullable @Size(max=80) String categoryLabel,
            @Nullable @Size(max=80) String packLabel,
            @Nullable @Size(max=4) List<@NotBlank @Size(max=240) String> followUps,
            @Nullable @Size(max=240) String vocabHint) {
        public Start(Mode type, String prompt, String stem, UUID speakerUserId, Integer durationSeconds,
                     List<String> statements, Integer oddIndex, String oddExplanation, List<String> options,
                     Integer answerIndex, String explanation, String answerText, QuizChain quizChain,
                     WordChain wordChain, SourceReference source, String flagAssetId) {
            this(type, prompt, stem, speakerUserId, durationSeconds, statements, oddIndex, oddExplanation,
                    options, answerIndex, explanation, answerText, quizChain, wordChain, source, flagAssetId,
                    null, null, null, null, null, null);
        }
    }
    @Serdeable public record QuizChain(@NotBlank @Size(max=80) String categoryLabel,
            @NotNull @Size(min=1,max=MAX_QUIZ_CHAIN_QUEUE_ITEMS) List<@NotNull @Valid QuizItem> items) {}
    @Serdeable public record QuizItem(@NotBlank @Size(max=200) String prompt,
            @NotNull @Size(min=2,max=4) List<@NotBlank @Size(max=160) String> options,
            @NotNull @Min(0) @Max(3) Integer answerIndex,
            @Nullable @Pattern(regexp="flag-(00[1-9]|0[1-9][0-9]|100)") String flagAssetId,
            @Nullable @Size(max=240) String explanation) {
        public QuizItem(String prompt, List<String> options, Integer answerIndex) {
            this(prompt, options, answerIndex, null, null);
        }
        public QuizItem(String prompt, List<String> options, Integer answerIndex, String flagAssetId) {
            this(prompt, options, answerIndex, flagAssetId, null);
        }
    }
    @Serdeable public record WordChain(@NotBlank @Size(max=80) String categoryLabel,
            @NotNull @Size(min=1,max=9) List<@NotNull @Valid WordItem> items) {}
    @Serdeable public record WordItem(@NotBlank @Size(max=200) String prompt,
            @NotBlank @Size(max=120) String answerText) {}
    @Serdeable public record SourceReference(@NotNull ContentProvider provider,
            @Nullable @Size(max=120) String reference, @Nullable @Size(max=80) String contributor,
            @Nullable @Size(max=40) String license, @Nullable @Pattern(regexp="[a-z]{2,3}") String language) {}
    @Serdeable public record Round(@Nullable UUID id, @Nullable UUID speakerUserId,
                                     @Nullable @PositiveOrZero Integer expectedTurn) {
        public Round(UUID id, UUID speakerUserId) {
            this(id, speakerUserId, null);
        }
    }
    @Serdeable public record QuizChainAction(@NotNull UUID id) {}
    @Serdeable public record StoryLine(@NotBlank @Size(max=300) String text, @Nullable UUID id,
                                          @Nullable @Min(0) Integer expectedTurn) {}
    @Serdeable public record CompleteStory(@NotNull UUID id) {}
    @Serdeable public record StoryConsentRequest(@NotNull UUID id, @NotNull StoryConsent consent) {}
    @Serdeable public record Statements(@NotNull UUID id, @NotNull @Size(min=3,max=3) List<@NotBlank @Size(max=140) String> statements,
            @NotNull @Min(0) @Max(2) Integer oddIndex, @Nullable @Size(max=240) String oddExplanation) {}
    @Serdeable public record WordGuess(@NotBlank @Size(max=120) String guess, @Nullable UUID id) {}
    @Serdeable public record Guess(@Nullable UUID id, @NotNull @Min(0) @Max(3) Integer choice) {}
    @Serdeable public record OpenPoll(@NotBlank @Size(max=140) String question,
            @NotBlank @Size(max=60) String optionA, @NotBlank @Size(max=60) String optionB,
            @Nullable Boolean anonymous, @Nullable Boolean hideResultsUntilClose,
            @Nullable @Min(15) @Max(600) Integer durationSeconds) {
        public OpenPoll(String question, String optionA, String optionB) {
            this(question, optionA, optionB, null, null, null);
        }
    }
    @Serdeable public record Vote(@Nullable UUID id, @NotNull Choice choice) {}
    @Serdeable public record Toggle(@NotNull Boolean enabled) {}
    @Serdeable public record Promotion(@NotNull SeatMode mode) {}
    @Serdeable public record Note(@Nullable @Size(max=100) String note) {}
    @Serdeable public record Answer(@NotNull Boolean accept, @Nullable UUID id) {}
}
