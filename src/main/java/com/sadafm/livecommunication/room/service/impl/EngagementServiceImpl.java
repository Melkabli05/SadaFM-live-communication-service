package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.room.content.EngagementSourceValidator;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.EngagementRepository.ActionResult;
import com.sadafm.livecommunication.room.repository.EngagementRepository.InviteResponse;
import com.sadafm.livecommunication.room.repository.EngagementRepository.Outcome;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.room.service.EngagementProgressService;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import com.sadafm.livecommunication.stage.service.StageSeatSynchronizer;
import com.sadafm.livecommunication.stage.service.StageSeatSynchronizer.SeatConfiguration;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.zalando.problem.ThrowableProblem;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Singleton
@Slf4j
@RequiredArgsConstructor
class EngagementServiceImpl implements EngagementService {
    private final EngagementRepository engagement;
    private final EngagementSourceValidator sourceValidator;
    private final HotSeatMicrophonePolicy microphonePolicy;
    private final StageRepository stage;
    private final StageSeatSynchronizer seatSynchronizer;
    private final LiveKitGateway gateway;
    private final RoomEvents events;
    private final EngagementProgressService progress;
    private final Clock clock;

    @Override
    public Engagement.Update start(UUID roomId, UUID userId, EngagementRequests.Start request) {
        if (request.durationSeconds() != null && request.type() != Engagement.Mode.HOT_SEAT
                && request.type() != Engagement.Mode.QUIZ_ROUND
                && request.type() != Engagement.Mode.WORD_CHALLENGE) {
            throw ProblemType.INVALID_INPUT.because("Duration can only be set for timed activities");
        }
        if (request.durationSeconds() != null) {
            int minimumDurationSeconds = request.type() == Engagement.Mode.HOT_SEAT ? 60 : 15;
            if (request.durationSeconds() < minimumDurationSeconds || request.durationSeconds() > 300) {
                throw ProblemType.INVALID_INPUT.because(
                        request.type() == Engagement.Mode.HOT_SEAT
                                ? "Activity duration must be between 60 and 300 seconds"
                                : "Question and word clue duration must be between 15 and 300 seconds");
            }
        }

        String prompt = TextSanitizer.cleanSingleLineWithinLimit(request.prompt(), 200);
        String stem = TextSanitizer.cleanSingleLineWithinLimit(request.stem(), 160);
        var statements = request.statements() == null ? null : request.statements().stream()
                .map(statement -> TextSanitizer.cleanSingleLineWithinLimit(statement, 140))
                .toList();
        var options = request.options() == null ? null : request.options().stream()
                .map(option -> TextSanitizer.cleanSingleLineWithinLimit(option, 160))
                .toList();
        String answerText = TextSanitizer.cleanSingleLineWithinLimit(request.answerText(), 120);
        String oddExplanation = TextSanitizer.cleanSingleLineWithinLimit(request.oddExplanation(), 240);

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
                    || request.answerIndex() >= options.size()
                    || options.stream().map(option -> option.strip().toLowerCase(Locale.ROOT))
                    .distinct().count() != options.size()) {
                throw ProblemType.INVALID_INPUT.because("A quiz needs a question, distinct options, and a valid answer");
            }
        } else if (request.options() != null || request.answerIndex() != null) {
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
        EngagementRequests.Start safe = new EngagementRequests.Start(request.type(), prompt, stem,
                request.speakerUserId(), request.durationSeconds(), statements, request.oddIndex(), oddExplanation,
                options, request.answerIndex(), answerText, sanitizeQuizChain(request.quizChain()),
                sanitizeWordChain(request.wordChain()), request.source(), sanitizeFlagAssetId(request.flagAssetId()));
        sourceValidator.validate(safe.source());
        Engagement.Update update = requireValue(engagement.start(roomId, userId, safe.type(), safe.prompt(), safe.stem(),
                safe.speakerUserId(), safe.durationSeconds(), safe.statements(), safe.oddIndex(), safe.oddExplanation(), safe.options(),
                safe.answerIndex(), safe.answerText(), safe.flagAssetId(), safe.quizChain(), safe.wordChain()));
        microphonePolicy.synchronize(
                roomId, UUID.fromString(engagement.hostId(roomId)), update.activity());
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update reveal(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireValue(engagement.activity(roomId, userId, "reveal", request.id(), request.speakerUserId()));
        announce(roomId, RoomEventType.ACTIVITY_REVEALED, update);
        return update;
    }

    @Override
    public Engagement.Update nextTurn(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireValue(engagement.activity(roomId, userId, "next", request.id(), request.speakerUserId()));
        if (update.activity() != null && update.activity().type() == Engagement.Mode.HOT_SEAT) {
            microphonePolicy.synchronize(
                    roomId, UUID.fromString(engagement.hostId(roomId)), update.activity());
        }
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update advanceQuizChain(UUID roomId, UUID userId,
                                               EngagementRequests.QuizChainAction request) {
        Engagement.Update update = requireValue(engagement.advanceQuizChain(roomId, userId, request.id()));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update stopQuizChain(UUID roomId, UUID userId,
                                            EngagementRequests.QuizChainAction request) {
        Engagement.Update update = requireValue(engagement.stopQuizChain(roomId, userId, request.id()));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update advanceWordChain(UUID roomId, UUID userId,
                                               EngagementRequests.QuizChainAction request) {
        Engagement.Update update = requireValue(engagement.advanceWordChain(roomId, userId, request.id()));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update stopWordChain(UUID roomId, UUID userId,
                                            EngagementRequests.QuizChainAction request) {
        Engagement.Update update = requireValue(engagement.stopWordChain(roomId, userId, request.id()));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update recordStoryLine(UUID roomId, UUID userId, String text) {
        String cleaned = TextSanitizer.cleanSingleLineWithinLimit(text, 300);
        if (cleaned == null) throw ProblemType.INVALID_INPUT.because("A story line cannot be empty");
        ActionResult<Engagement.Update> result = engagement.recordStoryLine(roomId, userId, cleaned, userId.toString());
        Engagement.Update update = requireValue(result);
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update recordWordGuess(UUID roomId, UUID userId, EngagementRequests.WordGuess request) {
        String cleaned = TextSanitizer.cleanSingleLineWithinLimit(request.guess(), 120);
        if (cleaned == null) throw ProblemType.INVALID_INPUT.because("A word guess cannot be empty");
        Engagement.Update update = requireValue(engagement.recordWordGuess(roomId, userId, cleaned, userId.toString()));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update revealWordHint(UUID roomId, UUID userId, UUID activityId) {
        Engagement.Update update = requireValue(engagement.revealWordHint(roomId, userId, activityId));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update submit(UUID roomId, UUID userId, EngagementRequests.Statements request) {
        var statements = request.statements().stream()
                .map(statement -> TextSanitizer.cleanSingleLineWithinLimit(statement, 140)).toList();
        if (statements.stream().anyMatch(Objects::isNull)) {
            throw ProblemType.INVALID_INPUT.because("Each statement must contain 1 to 140 visible characters");
        }
        String explanation = TextSanitizer.cleanSingleLineWithinLimit(request.oddExplanation(), 240);
        Engagement.Update update = requireValue(engagement.submit(roomId, userId, request.id(), statements,
                request.oddIndex(), explanation));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update guess(UUID roomId, UUID userId, EngagementRequests.Guess request) {
        Engagement.Update update = requireValue(engagement.guess(roomId, userId, request.id(), request.choice()));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public void clear(UUID roomId, UUID userId) {
        Engagement.Update update = requireValue(engagement.activity(roomId, userId, "clear", null, null));
        microphonePolicy.synchronize(roomId, UUID.fromString(engagement.hostId(roomId)), null);
        announce(roomId, RoomEventType.ACTIVITY_CLEARED, update);
    }

    @Override
    public Engagement.Update openPoll(UUID roomId, UUID userId, EngagementRequests.OpenPoll request) {
        String question = TextSanitizer.cleanSingleLineWithinLimit(request.question(), 140);
        String optionA = TextSanitizer.cleanSingleLineWithinLimit(request.optionA(), 60);
        String optionB = TextSanitizer.cleanSingleLineWithinLimit(request.optionB(), 60);
        if (question == null || optionA == null || optionB == null) {
            throw ProblemType.INVALID_INPUT.because("Poll question and options must contain visible text within the allowed limits");
        }
        Engagement.Update update = requireValue(engagement.openPoll(roomId, userId, question, optionA, optionB));
        announce(roomId, RoomEventType.POLL_OPENED, update);
        return update;
    }

    @Override
    public Engagement.Update vote(UUID roomId, UUID userId, EngagementRequests.Vote request) {
        Engagement.Update update = requireValue(engagement.vote(roomId, userId, request.id(), request.choice()));
        announce(roomId, RoomEventType.POLL_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update closePoll(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireValue(engagement.closePoll(roomId, userId, request.id()));
        announce(roomId, RoomEventType.POLL_CLOSED, update);
        return update;
    }

    @Override
    public Engagement.Update toggleMicroMic(UUID roomId, UUID userId, boolean enabled) {
        Engagement.Update update = requireValue(engagement.toggleMicroMic(roomId, userId, enabled));
        events.announceEngagement(roomId, RoomEventType.MICRO_MIC_UPDATED, update);
        return update;
    }

    @Override
    public void invite(UUID roomId, UUID userId, UUID targetUserId, EngagementRequests.Note request) {
        if (!gateway.isParticipantConnected(roomId, targetUserId)) {
            throw ProblemType.NOT_IN_ROOM.because("The selected listener is no longer connected");
        }
        String note = TextSanitizer.cleanSingleLineWithinLimit(request.note(), 100);
        Engagement.Invite invite = requireValue(engagement.invite(roomId, userId, targetUserId, note));
        events.announceTargetedEngagement(roomId, targetUserId, RoomEventType.MIC_INVITE,
                new Engagement.Update(0, clock.millis(), null, null, null, invite));
    }

    @Override
    public void respondToInvite(UUID roomId, UUID userId, EngagementRequests.Answer request) {
        InviteResponse response = engagement.respond(roomId, userId, request.id(), request.accept());
        switch (response.outcome()) {
            case DECLINED -> events.announceTargeted(roomId, RoomEventType.MIC_INVITE_DECLINED,
                    requirePresent(response.inviterId(), "Redis omitted the mic invite sender"));
            case SEATED -> finishSeat(roomId, userId, requirePresent(response.seat(), "Redis omitted the seat assignment").joinedAt(), 0);
            default -> throw problem(response.outcome());
        }
    }

    @Override
    public void joinMicroMic(UUID roomId, UUID userId) {
        ActionResult<Engagement.SeatPass> result = engagement.microJoin(roomId, userId);
        if (result.outcome() == Outcome.FORBIDDEN) {
            throw ProblemType.NOT_IN_ROOM.because("Micro-Mic is unavailable");
        }
        Engagement.SeatPass seat = requireOutcome(result, Outcome.SEATED);
        finishSeat(roomId, userId, seat.joinedAt(), seat.softExpiresAt());
    }

    @Override
    public void promoteMicroMic(UUID roomId, UUID userId, UUID targetUserId) {
        Engagement.SeatPass seat = requireOutcome(engagement.promoteMicro(roomId, userId, targetUserId), Outcome.SEATED);
        finishSeat(roomId, targetUserId, seat.joinedAt(), seat.softExpiresAt());
    }

    @Override
    public void extendMicroMic(UUID roomId, UUID userId, UUID targetUserId) {
        long expiresAt = requireValue(engagement.extendMicro(roomId, userId, targetUserId));
        gateway.updateParticipantAttributes(roomId, targetUserId, Map.of(
                "seatMode", "MICRO_MIC", "softExpiresAt", Long.toString(expiresAt)));
        events.announceWithExpiry(roomId, RoomEventType.MICRO_MIC_UPDATED, targetUserId, Instant.ofEpochMilli(expiresAt));
    }

    private static <T> T requireValue(ActionResult<T> result) {
        if (result.outcome() != Outcome.OK) throw problem(result.outcome());
        return requirePresent(result.value(), "Redis omitted the engagement result");
    }

    private static EngagementRequests.QuizChain sanitizeQuizChain(EngagementRequests.QuizChain request) {
        if (request == null) return null;
        String categoryLabel = TextSanitizer.cleanSingleLineWithinLimit(request.categoryLabel(), 80);
        if (categoryLabel == null || request.items() == null || request.items().isEmpty()
                || request.items().size() > EngagementRequests.MAX_QUIZ_CHAIN_QUEUE_ITEMS) {
            throw ProblemType.INVALID_INPUT.because("Quiz chain details are invalid");
        }
        var items = request.items().stream().map(EngagementServiceImpl::sanitizeQuizItem).toList();
        return new EngagementRequests.QuizChain(categoryLabel, items);
    }

    private static EngagementRequests.QuizItem sanitizeQuizItem(EngagementRequests.QuizItem item) {
        if (item == null || item.options() == null) {
            throw ProblemType.INVALID_INPUT.because("Quiz chain contains an invalid question");
        }
        String prompt = TextSanitizer.cleanSingleLineWithinLimit(item.prompt(), 200);
        var options = item.options().stream()
                .map(option -> TextSanitizer.cleanSingleLineWithinLimit(option, 160))
                .toList();
        if (prompt == null || options.size() < 2 || options.size() > 4
                || options.stream().anyMatch(Objects::isNull) || item.answerIndex() == null
                || item.answerIndex() < 0 || item.answerIndex() >= options.size()
                || options.stream().map(option -> option.strip().toLowerCase(Locale.ROOT))
                .distinct().count() != options.size()) {
            throw ProblemType.INVALID_INPUT.because("Quiz chain contains an invalid question");
        }
        return new EngagementRequests.QuizItem(
                prompt, options, item.answerIndex(), sanitizeFlagAssetId(item.flagAssetId()));
    }

    private static String sanitizeFlagAssetId(String flagAssetId) {
        if (flagAssetId == null) return null;
        if (!flagAssetId.matches("flag-(00[1-9]|0[1-9][0-9]|100)")) {
            throw ProblemType.INVALID_INPUT.because("Quiz flag image is invalid");
        }
        return flagAssetId;
    }

    private static EngagementRequests.WordChain sanitizeWordChain(EngagementRequests.WordChain request) {
        if (request == null) return null;
        String categoryLabel = TextSanitizer.cleanSingleLineWithinLimit(request.categoryLabel(), 80);
        if (categoryLabel == null || request.items() == null || request.items().isEmpty()
                || request.items().size() > 9) {
            throw ProblemType.INVALID_INPUT.because("Word chain details are invalid");
        }
        var items = request.items().stream().map(EngagementServiceImpl::sanitizeWordItem).toList();
        return new EngagementRequests.WordChain(categoryLabel, items);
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

    private static <T> T requireOutcome(ActionResult<T> result, Outcome expected) {
        if (result.outcome() != expected) throw problem(result.outcome());
        return requirePresent(result.value(), "Redis omitted the engagement result");
    }

    private static <T> T requirePresent(T value, String message) {
        if (value == null) throw new IllegalStateException(message);
        return value;
    }

    private static ThrowableProblem problem(Outcome outcome) {
        return switch (outcome) {
            case FORBIDDEN -> ProblemType.NOT_ROOM_MODERATOR.because("Only a room moderator can do this");
            case TURN_LOCKED -> ProblemType.MIC_TURN_LOCKED.because(
                    "The microphone is locked until your Hot Seat turn.");
            case HOST_ONLY -> ProblemType.NOT_ROOM_HOST.because("Only the host can set an activity duration");
            case NOT_IN_ROOM, ABSENT -> ProblemType.NOT_IN_ROOM.because("Participant is not currently in the room");
            case NOT_SEATED -> ProblemType.NOT_IN_ROOM.because("The selected participant is not on stage");
            case FULL -> ProblemType.STAGE_FULL.because("All stage seats are taken");
            case ON_STAGE -> ProblemType.ALREADY_ON_STAGE.because("The selected participant is already on stage");
            case TOO_FAST, MIC_INVITE_TOO_FAST -> ProblemType.MIC_INVITE_TOO_FAST.because(
                    "This listener has already received a mic invite recently");
            case POLL_TOO_FAST -> ProblemType.POLL_VOTE_TOO_FAST.because("Wait a moment before voting again");
            case CHOICE_TOO_FAST -> ProblemType.ACTIVITY_VOTE_TOO_FAST.because(
                    "Wait a moment before changing your answer");
            case GUESS_TOO_FAST -> ProblemType.COMMENTING_TOO_FAST.because("Wait before sending another word guess");
            case ROUND_CHANGED -> ProblemType.ACTIVITY_NOT_FOUND.because("The activity has changed or ended");
            case NO_INVITE -> ProblemType.MIC_INVITE_NOT_FOUND.because("The mic invite has expired");
            case NOT_QUEUED -> ProblemType.STAGE_FULL.because("Could not start the Micro-Mic pass");
            case ROOM_CLOSED -> ProblemType.VOICE_ROOM_NOT_FOUND.because("Room is closed");
            case INVALID_CHOICE -> ProblemType.INVALID_INPUT.because("Choose an answer from this round");
            case OK, VOTED, DECLINED, SEATED -> throw new IllegalStateException("A successful engagement outcome cannot become a problem");
        };
    }

    private void finishSeat(UUID roomId, UUID userId, long joinedAt, long softExpiresAt) {
        seatSynchronizer.configureSeat(roomId, userId, () -> {
            RoomAuthority authority = userId.toString().equals(engagement.hostId(roomId)) ? RoomAuthority.HOST
                    : stage.isModerator(roomId, userId) ? RoomAuthority.MODERATOR : RoomAuthority.MEMBER;
            return new SeatConfiguration(authority, joinedAt, softExpiresAt);
        });
        events.announceStage(roomId, RoomEventType.STAGE_UPDATED, userId);
    }

    private void announce(UUID roomId, RoomEventType type, Engagement.Update update) {
        List<Engagement.ProgressEvent> pending = update.progressEvents();
        if (pending != null && !pending.isEmpty()) {
            try {
                progress.record(pending);
                engagement.acknowledgeProgress(roomId, pending);
            } catch (RuntimeException e) {
                log.warn("Could not persist engagement progress for room {}", roomId, e);
            }
        }
        events.announceEngagement(roomId, type, update);
    }
}
