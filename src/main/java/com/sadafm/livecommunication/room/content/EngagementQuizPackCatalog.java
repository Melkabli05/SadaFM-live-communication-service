package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.dto.request.EngagementRequests.QuizPackSelection;
import com.sadafm.livecommunication.shared.config.ProblemType;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.io.ResourceResolver;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Singleton
public class EngagementQuizPackCatalog {
    private final Map<String, QuizPack> packs;

    public EngagementQuizPackCatalog(ResourceResolver resources, ObjectMapper json) {
        try (InputStream input = resources.getResourceAsStream("classpath:engagement/quiz-packs.json")
                .orElseThrow(() -> new IllegalStateException("Quiz pack catalog is missing"))) {
            packs = json.readValue(input, io.micronaut.core.type.Argument.listOf(QuizPack.class)).stream()
                    .collect(Collectors.toUnmodifiableMap(QuizPack::id, Function.identity()));
        } catch (IOException e) {
            throw new IllegalStateException("Could not load the quiz pack catalog", e);
        }
    }

    public ResolvedPack resolve(QuizPackSelection selection) {
        QuizPack pack = packs.get(selection.packId());
        if (pack == null || selection.questionIds().size() > pack.items().size()
                || new HashSet<>(selection.questionIds()).size() != selection.questionIds().size()) {
            throw ProblemType.INVALID_INPUT.because("Quiz pack selection is invalid");
        }

        Map<String, QuizQuestion> questions = pack.items().stream()
                .collect(Collectors.toUnmodifiableMap(QuizQuestion::id, Function.identity()));
        List<QuizQuestion> selected = selection.questionIds().stream()
                .map(questions::get)
                .toList();
        if (selected.stream().anyMatch(java.util.Objects::isNull)) {
            throw ProblemType.INVALID_INPUT.because("Quiz pack selection is invalid");
        }
        return new ResolvedPack(pack.title(), selected);
    }

    public record ResolvedPack(String title, List<QuizQuestion> questions) {}

    @Serdeable
    public record QuizPack(String id, String seriesId, String languageCode, String title, String description,
                           String icon, String categoryId, String categoryLabel, List<QuizQuestion> items) {}

    @Serdeable
    public record QuizQuestion(String id, String prompt, List<String> options, int answerIndex,
                               @Nullable String flagAssetId, String categoryId, String categoryLabel,
                               String difficulty, @Nullable String explanation) {}
}
