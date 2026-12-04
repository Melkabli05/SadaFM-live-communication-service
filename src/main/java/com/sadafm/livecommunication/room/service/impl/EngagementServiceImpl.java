package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.EngagementRepository.ActionResult;
import com.sadafm.livecommunication.room.repository.EngagementRepository.InviteResponse;
import com.sadafm.livecommunication.room.repository.EngagementRepository.Outcome;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.config.TextSanitizer;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import org.zalando.problem.ThrowableProblem;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class EngagementServiceImpl implements EngagementService {
    private final EngagementRepository engagement;
    private final StageRepository stage;
    private final LiveKitGateway gateway;
    private final RoomEvents events;
    private final Clock clock;

    @Override
    public Engagement.Update start(UUID roomId, UUID userId, EngagementRequests.Start request) {
        if (request.durationSeconds() != null && request.type() != Engagement.Mode.HOT_SEAT) {
            throw ProblemType.INVALID_INPUT.because("Duration can only be set for hot seat activities");
        }
        if (request.durationSeconds() != null
                && (request.durationSeconds() < 60 || request.durationSeconds() > 300)) {
            throw ProblemType.INVALID_INPUT.because("Hot seat duration must be between 60 and 300 seconds");
        }
        if (request.type() == Engagement.Mode.HOT_SEAT && visible(request.prompt(), 200) == null) {
            throw ProblemType.INVALID_INPUT.because("Hot seat prompt is required");
        }
        if (request.type() == Engagement.Mode.FINISH_SENTENCE && visible(request.stem(), 160) == null) {
            throw ProblemType.INVALID_INPUT.because("Sentence stem is required");
        }
        if (request.type() == Engagement.Mode.TWO_TRUTHS && (request.statements() == null) != (request.oddIndex() == null)) {
            throw ProblemType.INVALID_INPUT.because("Statements and odd index must be sent together");
        }
        if (request.type() == Engagement.Mode.TWO_TRUTHS && request.statements() != null
                && request.statements().stream().anyMatch(statement -> visible(statement, 140) == null)) {
            throw ProblemType.INVALID_INPUT.because("Each statement must contain 1 to 140 visible characters");
        }
        EngagementRequests.Start safe = new EngagementRequests.Start(request.type(), visible(request.prompt(), 200),
                visible(request.stem(), 160), request.speakerUserId(), request.durationSeconds(),
                request.statements() == null ? null : request.statements().stream().map(statement -> visible(statement, 140)).toList(),
                request.oddIndex());
        Engagement.Update update = requireUpdate(engagement.start(roomId, userId, safe.type(), safe.prompt(), safe.stem(),
                safe.speakerUserId(), safe.durationSeconds(), safe.statements(), safe.oddIndex()));
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update reveal(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireUpdate(engagement.activity(roomId, userId, "reveal", request.id(), request.speakerUserId()));
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_REVEALED, update);
        return update;
    }

    @Override
    public Engagement.Update nextTurn(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireUpdate(engagement.activity(roomId, userId, "next", request.id(), request.speakerUserId()));
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update submit(UUID roomId, UUID userId, EngagementRequests.Statements request) {
        var statements = request.statements().stream().map(statement -> visible(statement, 140)).toList();
        if (statements.stream().anyMatch(java.util.Objects::isNull)) {
            throw ProblemType.INVALID_INPUT.because("Each statement must contain 1 to 140 visible characters");
        }
        Engagement.Update update = requireUpdate(engagement.submit(roomId, userId, request.id(), statements, request.oddIndex()));
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public void guess(UUID roomId, UUID userId, EngagementRequests.Guess request) {
        requireOutcome(engagement.guess(roomId, userId, request.id(), request.choice()), Outcome.VOTED);
    }

    @Override
    public void clear(UUID roomId, UUID userId) {
        Engagement.Update update = requireUpdate(engagement.activity(roomId, userId, "clear", null, null));
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_CLEARED, update);
    }

    @Override
    public Engagement.Update openPoll(UUID roomId, UUID userId, EngagementRequests.OpenPoll request) {
        String question = visible(request.question(), 140);
        String optionA = visible(request.optionA(), 60);
        String optionB = visible(request.optionB(), 60);
        if (question == null || optionA == null || optionB == null) {
            throw ProblemType.INVALID_INPUT.because("Poll question and options must contain visible text within the allowed limits");
        }
        Engagement.Update update = requireUpdate(engagement.openPoll(roomId, userId, question, optionA, optionB));
        events.announceEngagement(roomId, RoomEventType.POLL_OPENED, update);
        return update;
    }

    @Override
    public Engagement.Update vote(UUID roomId, UUID userId, EngagementRequests.Vote request) {
        Engagement.Update update = requireUpdate(engagement.vote(roomId, userId, request.id(), request.choice()));
        events.announceEngagement(roomId, RoomEventType.POLL_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update closePoll(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = requireUpdate(engagement.closePoll(roomId, userId, request.id()));
        events.announceEngagement(roomId, RoomEventType.POLL_CLOSED, update);
        return update;
    }

    @Override
    public Engagement.Update toggleMicroMic(UUID roomId, UUID userId, boolean enabled) {
        Engagement.Update update = requireUpdate(engagement.toggleMicroMic(roomId, userId, enabled));
        events.announceEngagement(roomId, RoomEventType.MICRO_MIC_UPDATED, update);
        return update;
    }

    @Override
    public void invite(UUID roomId, UUID userId, UUID targetUserId, EngagementRequests.Note request) {
        if (!gateway.isParticipantConnected(roomId, targetUserId)) {
            throw ProblemType.NOT_IN_ROOM.because("The selected listener is no longer connected");
        }
        String note = visible(request.note(), 100);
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

    private static Engagement.Update requireUpdate(ActionResult<Engagement.Update> result) {
        return requireValue(result);
    }

    private static <T> T requireValue(ActionResult<T> result) {
        if (result.outcome() != Outcome.OK) throw problem(result.outcome());
        return requirePresent(result.value(), "Redis omitted the engagement result");
    }

    private static <T> T requireOutcome(ActionResult<T> result, Outcome expected) {
        if (result.outcome() != expected) throw problem(result.outcome());
        return requirePresent(result.value(), "Redis omitted the engagement result");
    }

    private static void requireOutcome(Outcome actual, Outcome expected) {
        if (actual != expected) throw problem(actual);
    }

    private static <T> T requirePresent(T value, String message) {
        if (value == null) throw new IllegalStateException(message);
        return value;
    }

    private static ThrowableProblem problem(Outcome outcome) {
        return switch (outcome) {
            case FORBIDDEN -> ProblemType.NOT_ROOM_MODERATOR.because("Only a room moderator can do this");
            case HOST_ONLY -> ProblemType.NOT_ROOM_HOST.because("Only the host can set an activity duration");
            case NOT_IN_ROOM, ABSENT -> ProblemType.NOT_IN_ROOM.because("Participant is not currently in the room");
            case NOT_SEATED -> ProblemType.NOT_IN_ROOM.because("The selected participant is not on stage");
            case FULL -> ProblemType.STAGE_FULL.because("All stage seats are taken");
            case ON_STAGE -> ProblemType.ALREADY_ON_STAGE.because("The selected participant is already on stage");
            case TOO_FAST -> ProblemType.MIC_INVITE_TOO_FAST.because("This listener has already received a mic invite recently");
            case ROUND_CHANGED -> ProblemType.ACTIVITY_NOT_FOUND.because("The activity has changed or ended");
            case NO_INVITE -> ProblemType.MIC_INVITE_NOT_FOUND.because("The mic invite has expired");
            case NOT_QUEUED -> ProblemType.STAGE_FULL.because("Could not start the Micro-Mic pass");
            case ROOM_CLOSED -> ProblemType.VOICE_ROOM_NOT_FOUND.because("Room is closed");
            case OK, VOTED, DECLINED, SEATED -> throw new IllegalStateException("A successful engagement outcome cannot become a problem");
        };
    }

    private void finishSeat(UUID roomId, UUID userId, long joinedAt, long softExpiresAt) {
        try {
            stage.clearUserMuteStates(roomId, userId);
            stage.setSelfMuted(roomId, userId, true);
            String host = engagement.hostId(roomId);
            String authority = userId.toString().equals(host) ? "HOST"
                    : stage.isModerator(roomId, userId) ? "MODERATOR" : "MEMBER";
            var attributes = new LinkedHashMap<String, String>();
            attributes.put("authority", authority);
            attributes.put("position", "ON_STAGE");
            attributes.put("seatJoinedAt", Long.toString(joinedAt));
            if (softExpiresAt > 0) {
                attributes.put("seatMode", "MICRO_MIC");
                attributes.put("softExpiresAt", Long.toString(softExpiresAt));
            }
            gateway.updateParticipantState(roomId, userId, true, Map.copyOf(attributes));
        } catch (RuntimeException failure) {
            rollbackSeat(roomId, userId, failure);
            throw failure;
        }
        events.announceStage(roomId, RoomEventType.STAGE_UPDATED, userId);
    }

    private void rollbackSeat(UUID roomId, UUID userId, RuntimeException failure) {
        try {
            stage.releaseSeatOnly(roomId, userId);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
        try {
            stage.clearUserMuteStates(roomId, userId);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
        try {
            gateway.updateParticipantState(roomId, userId, false, Map.of(
                    "position", "AUDIENCE",
                    "seatJoinedAt", "",
                    "seatMode", "",
                    "softExpiresAt", ""));
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }

    private static String visible(String value, int limit) {
        if (value == null) return null;
        String cleaned = TextSanitizer.cleanSingleLine(value);
        if (cleaned == null || cleaned.length() > limit) return null;
        return cleaned;
    }
}
