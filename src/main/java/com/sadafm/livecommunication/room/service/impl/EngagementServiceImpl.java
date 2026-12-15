package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.room.content.EngagementQuizPackCatalog;
import com.sadafm.livecommunication.room.content.EngagementQuizPackCatalog.QuizQuestion;
import com.sadafm.livecommunication.room.content.EngagementSourceValidator;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomAuthority;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.EngagementRepository.ActionResult;
import com.sadafm.livecommunication.room.repository.EngagementRepository.InviteResponse;
import com.sadafm.livecommunication.room.repository.EngagementRepository.Outcome;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.room.service.HotSeatMicrophonePolicy;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import com.sadafm.livecommunication.stage.dto.request.QueueJoinRequest;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.core.annotation.Nullable;
import com.sadafm.livecommunication.stage.service.StageSeatSynchronizer;
import com.sadafm.livecommunication.stage.service.StageSeatSynchronizer.SeatConfiguration;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import org.zalando.problem.ThrowableProblem;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class EngagementServiceImpl implements EngagementService {
    private final EngagementRepository engagement;
    private final EngagementSourceValidator sourceValidator;
    private final EngagementQuizPackCatalog quizPacks;
    private final EngagementRequestNormalizer requests;
    private final HotSeatMicrophonePolicy microphonePolicy;
    private final StageRepository stage;
    private final StageSeatSynchronizer seatSynchronizer;
    private final VoiceRoomService rooms;
    private final RoomAccessValidator access;
    private final LiveKitGateway gateway;
    private final RoomEvents events;
    private final EngagementUpdatePublisher updates;
    private final EngagementTimerService timers;
    private final Clock clock;

    @Override
    public Engagement.Update start(UUID roomId, UUID userId, EngagementRequests.Start request) {
        EngagementRequests.Start resolved = resolvePack(request);
        if (resolved.durationSeconds() != null && resolved.type() != Engagement.Mode.HOT_SEAT
                && resolved.type() != Engagement.Mode.QUIZ_ROUND
                && resolved.type() != Engagement.Mode.WORD_CHALLENGE) {
            throw ProblemType.INVALID_INPUT.because("Duration can only be set for timed activities");
        }
        if (resolved.durationSeconds() != null) {
            int minimumDurationSeconds = resolved.type() == Engagement.Mode.HOT_SEAT ? 60 : 15;
            if (resolved.durationSeconds() < minimumDurationSeconds || resolved.durationSeconds() > 300) {
                throw ProblemType.INVALID_INPUT.because(
                        resolved.type() == Engagement.Mode.HOT_SEAT
                                ? "Activity duration must be between 60 and 300 seconds"
                                : "Question and word clue duration must be between 15 and 300 seconds");
            }
        }

        EngagementRequests.Start safe = requests.normalize(resolved);
        sourceValidator.validate(safe.source());
        Engagement.Update update = requireValue(engagement.start(roomId, userId, safe.type(), safe.prompt(), safe.stem(),
                safe.speakerUserId(), safe.durationSeconds(), safe.statements(), safe.oddIndex(), safe.oddExplanation(), safe.options(),
                safe.answerIndex(), safe.explanation(), safe.answerText(), safe.flagAssetId(), safe.quizChain(),
                safe.wordChain(), safe.difficulty(), safe.categoryLabel(), safe.packLabel(), safe.followUps(),
                safe.vocabHint()));
        microphonePolicy.synchronize(
                roomId, UUID.fromString(engagement.hostId(roomId)), update.activity());
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    private EngagementRequests.Start resolvePack(EngagementRequests.Start request) {
        var selection = request.quizPackSelection();
        if (selection == null) return request;
        if (request.type() != Engagement.Mode.QUIZ_ROUND || request.prompt() != null || request.options() != null
                || request.answerIndex() != null || request.quizChain() != null || request.wordChain() != null
                || request.statements() != null || request.answerText() != null || request.source() != null
                || request.flagAssetId() != null || request.stem() != null || request.oddIndex() != null
                || request.oddExplanation() != null || request.explanation() != null) {
            throw ProblemType.INVALID_INPUT.because("Quiz pack selection cannot be mixed with custom quiz content");
        }

        var pack = quizPacks.resolve(selection);
        QuizQuestion first = pack.questions().getFirst();
        var queued = pack.questions().stream().skip(1)
                .map(question -> new EngagementRequests.QuizItem(question.prompt(), question.options(),
                        question.answerIndex(), question.flagAssetId(), question.explanation()))
                .toList();
        var chain = queued.isEmpty() ? null : new EngagementRequests.QuizChain(pack.title(), queued);
        return new EngagementRequests.Start(Engagement.Mode.QUIZ_ROUND, first.prompt(), null,
                request.speakerUserId(), request.durationSeconds(), null, null, null, first.options(),
                first.answerIndex(), first.explanation(), null, chain, null, null, first.flagAssetId());
    }

    @Override
    public Engagement.Update reveal(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireValue(engagement.activity(roomId, userId, "reveal", request.id(), request.speakerUserId()));
        announce(roomId, RoomEventType.ACTIVITY_REVEALED, update);
        return update;
    }

    @Override
    public Engagement.Update nextTurn(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireValue(engagement.activity(roomId, userId, "next",
                request.id(), request.speakerUserId(), request.expectedTurn()));
        if (update.activity() != null && update.activity().type() == Engagement.Mode.HOT_SEAT) {
            microphonePolicy.synchronize(
                    roomId, UUID.fromString(engagement.hostId(roomId)), update.activity());
        }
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
    public Engagement.Update recordStoryLine(UUID roomId, UUID userId, EngagementRequests.StoryLine request) {
        String cleaned = TextSanitizer.cleanSingleLineWithinLimit(request.text(), 300);
        if (cleaned == null) throw ProblemType.INVALID_INPUT.because("A story line cannot be empty");
        ActionResult<Engagement.Update> result = engagement.recordStoryLine(
                roomId, userId, cleaned, userId.toString(), request.id(), request.expectedTurn());
        Engagement.Update update = requireValue(result);
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update completeStory(UUID roomId, UUID userId, UUID activityId) {
        Engagement.Update update = requireValue(engagement.completeStory(roomId, userId, activityId));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update recordStoryConsent(UUID roomId, UUID userId, UUID activityId,
                                                Engagement.StoryConsent consent) {
        Engagement.Update update = requireValue(engagement.recordStoryConsent(roomId, userId, activityId, consent));
        announce(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update recordWordGuess(UUID roomId, UUID userId, EngagementRequests.WordGuess request) {
        String cleaned = TextSanitizer.cleanSingleLineWithinLimit(request.guess(), 120);
        if (cleaned == null) throw ProblemType.INVALID_INPUT.because("A word guess cannot be empty");
        Engagement.Update update = requireValue(engagement.recordWordGuess(
                roomId, userId, cleaned, userId.toString(), request.id()));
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
        boolean anonymous = !Boolean.FALSE.equals(request.anonymous());
        boolean hideResultsUntilClose = Boolean.TRUE.equals(request.hideResultsUntilClose());
        Long endsAt = request.durationSeconds() == null ? null
                : clock.millis() + request.durationSeconds() * 1000L;
        Engagement.Update update = requireValue(engagement.openPoll(roomId, userId, question, optionA, optionB,
                anonymous, hideResultsUntilClose, endsAt));
        timers.schedulePoll(roomId, update.poll());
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
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireModeratorOrHost(room, userId, "invite listeners to the stage");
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
    public void joinMicroMic(UUID roomId, UUID userId, @Nullable QueueJoinRequest request) {
        ActionResult<Engagement.SeatPass> result = engagement.microJoin(roomId, userId);
        if (result.outcome() == Outcome.FORBIDDEN) {
            throw ProblemType.NOT_IN_ROOM.because("Micro-Mic is unavailable");
        }
        if (result.outcome() == Outcome.FULL) {
            // Stage full: queue for a 30s mic instead of failing. Mode is
            // forced to MICRO_MIC whatever the client sent.
            var queued = new QueueJoinRequest(
                    request == null ? null : request.intent(),
                    Engagement.SeatMode.MICRO_MIC,
                    request != null && request.shareIntentOrFalse());
            switch (stage.raiseHand(roomId, userId, queued)) {
                case QUEUED, ALREADY_QUEUED -> {
                    gateway.updateParticipantAttributes(roomId, userId, Map.of("position", "QUEUED"));
                    events.announceStage(roomId, RoomEventType.HAND_RAISED, userId);
                    return;
                }
                case ALREADY_ON_STAGE -> throw ProblemType.ALREADY_ON_STAGE.because(userId + " is already on stage");
                case MODERATOR -> throw ProblemType.STAGE_FULL.because("All stage seats are taken");
            }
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
            case NOT_DUE -> ProblemType.ACTIVITY_NOT_FOUND.because("The activity timer has not ended");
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
        if (type == RoomEventType.ACTIVITY_UPDATED || type == RoomEventType.ACTIVITY_REVEALED
                || type == RoomEventType.ACTIVITY_CLEARED) {
            timers.refresh(roomId, update.activity());
        }
        updates.publish(roomId, type, update);
    }
}
