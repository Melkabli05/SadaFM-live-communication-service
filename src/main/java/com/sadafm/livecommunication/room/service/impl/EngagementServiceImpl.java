package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.room.domain.RoomEventType;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.room.service.RoomEvents;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.config.TextSanitizer;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class EngagementServiceImpl implements EngagementService {
    private final EngagementRepository engagement;
    private final StageRepository stage;
    private final LiveKitGateway gateway;
    private final RoomEvents events;

    @Override
    public Engagement.Update start(UUID roomId, UUID userId, EngagementRequests.Start request) {
        if (request.durationSeconds() != null && request.type() != Engagement.Mode.HOT_SEAT) {
            throw ProblemType.INVALID_INPUT.because("Duration can only be set for hot seat activities");
        }
        if (request.type() == Engagement.Mode.HOT_SEAT && request.durationSeconds() != null
                && request.durationSeconds() != 60 && request.durationSeconds() != 120) {
            throw ProblemType.INVALID_INPUT.because("Hot seat duration must be 60 or 120 seconds");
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
        Engagement.Update update = engagement.start(roomId, userId, safe.type(), safe.prompt(), safe.stem(), safe.speakerUserId(),
                safe.durationSeconds(), safe.statements(), safe.oddIndex());
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update reveal(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = engagement.activity(roomId, userId, "reveal", request.id(), request.speakerUserId());
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_REVEALED, update);
        return update;
    }

    @Override
    public Engagement.Update nextTurn(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = engagement.activity(roomId, userId, "next", request.id(), request.speakerUserId());
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update submit(UUID roomId, UUID userId, EngagementRequests.Statements request) {
        var statements = request.statements().stream().map(statement -> visible(statement, 140)).toList();
        if (statements.stream().anyMatch(java.util.Objects::isNull)) {
            throw ProblemType.INVALID_INPUT.because("Each statement must contain 1 to 140 visible characters");
        }
        Engagement.Update update = engagement.submit(roomId, userId, request.id(), statements, request.oddIndex());
        events.announceEngagement(roomId, RoomEventType.ACTIVITY_UPDATED, update);
        return update;
    }

    @Override
    public void guess(UUID roomId, UUID userId, EngagementRequests.Guess request) {
        engagement.guess(roomId, userId, request.id(), request.choice());
    }

    @Override
    public void clear(UUID roomId, UUID userId) {
        Engagement.Update update = engagement.activity(roomId, userId, "clear", null, null);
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
        Engagement.Update update = engagement.openPoll(roomId, userId, question, optionA, optionB);
        events.announceEngagement(roomId, RoomEventType.POLL_OPENED, update);
        return update;
    }

    @Override
    public Engagement.Update vote(UUID roomId, UUID userId, EngagementRequests.Vote request) {
        Engagement.Update update = engagement.vote(roomId, userId, request.id(), request.choice());
        events.announceEngagement(roomId, RoomEventType.POLL_UPDATED, update);
        return update;
    }

    @Override
    public Engagement.Update closePoll(UUID roomId, UUID userId, EngagementRequests.Round request) {
        Engagement.Update update = engagement.closePoll(roomId, userId, request.id());
        events.announceEngagement(roomId, RoomEventType.POLL_CLOSED, update);
        return update;
    }

    @Override
    public Engagement.Update toggleMicroMic(UUID roomId, UUID userId, boolean enabled) {
        Engagement.Update update = engagement.toggleMicroMic(roomId, userId, enabled);
        events.announceEngagement(roomId, RoomEventType.MICRO_MIC_UPDATED, update);
        return update;
    }

    @Override
    public void invite(UUID roomId, UUID userId, UUID targetUserId, EngagementRequests.Note request) {
        if (!gateway.isParticipantConnected(roomId, targetUserId)) {
            throw ProblemType.NOT_IN_ROOM.because("The selected listener is no longer connected");
        }
        String note = visible(request.note(), 100);
        Engagement.Invite invite = engagement.invite(roomId, userId, targetUserId, note);
        events.announceTargetedEngagement(roomId, targetUserId, RoomEventType.MIC_INVITE,
                new Engagement.Update(0, System.currentTimeMillis(), null, null, null, invite));
    }

    @Override
    public void respondToInvite(UUID roomId, UUID userId, EngagementRequests.Answer request) {
        String[] result = engagement.respond(roomId, userId, request.id(), request.accept());
        if ("DECLINED".equals(result[0])) {
            events.announceTargeted(roomId, RoomEventType.MIC_INVITE_DECLINED, UUID.fromString(result[1]));
        } else if ("SEATED".equals(result[0])) {
            finishSeat(roomId, userId, Long.parseLong(result[1]), 0);
        } else {
            throw ProblemType.MIC_INVITE_NOT_FOUND.because("The mic invite has expired");
        }
    }

    @Override
    public void joinMicroMic(UUID roomId, UUID userId) {
        String[] result = engagement.microJoin(roomId, userId);
        if (!"SEATED".equals(result[0])) throw ProblemType.NOT_IN_ROOM.because("Micro-Mic is unavailable");
        finishSeat(roomId, userId, Long.parseLong(result[1]), Long.parseLong(result[2]));
    }

    @Override
    public void promoteMicroMic(UUID roomId, UUID userId, UUID targetUserId) {
        String[] result = engagement.promoteMicro(roomId, userId, targetUserId);
        if (!"SEATED".equals(result[0])) throw ProblemType.STAGE_FULL.because("Could not start the Micro-Mic pass");
        finishSeat(roomId, targetUserId, Long.parseLong(result[1]), Long.parseLong(result[2]));
    }

    @Override
    public void extendMicroMic(UUID roomId, UUID userId, UUID targetUserId) {
        long expiresAt = Long.parseLong(engagement.extendMicro(roomId, userId, targetUserId));
        gateway.updateParticipantAttributes(roomId, targetUserId, Map.of(
                "seatMode", "MICRO_MIC", "softExpiresAt", Long.toString(expiresAt)));
        events.announceWithExpiry(roomId, RoomEventType.MICRO_MIC_UPDATED, targetUserId, Instant.ofEpochMilli(expiresAt));
    }

    private void finishSeat(UUID roomId, UUID userId, long joinedAt, long softExpiresAt) {
        stage.clearUserMuteStates(roomId, userId);
        stage.setSelfMuted(roomId, userId, true);
        String host = engagement.hostId(roomId);
        String authority = userId.toString().equals(host) ? "HOST"
                : stage.isModerator(roomId, userId) ? "MODERATOR" : "MEMBER";
        var attributes = new java.util.LinkedHashMap<String,String>();
        attributes.put("authority", authority);
        attributes.put("position", "ON_STAGE");
        attributes.put("seatJoinedAt", Long.toString(joinedAt));
        if (softExpiresAt > 0) {
            attributes.put("seatMode", "MICRO_MIC");
            attributes.put("softExpiresAt", Long.toString(softExpiresAt));
        }
        try {
            gateway.updateParticipantState(roomId, userId, true, Map.copyOf(attributes));
        } catch (RuntimeException e) {
            stage.releaseSeatOnly(roomId, userId);
            stage.clearUserMuteStates(roomId, userId);
            try {
                gateway.updateParticipantState(roomId, userId, false, Map.of("authority", authority, "position", "AUDIENCE"));
            } catch (RuntimeException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            events.announceStage(roomId, RoomEventType.STAGE_UPDATED, userId);
            throw e;
        }
        events.announceStage(roomId, RoomEventType.STAGE_UPDATED, userId);
    }

    private static String visible(String value, int limit) {
        if (value == null) return null;
        String cleaned = TextSanitizer.cleanSingleLine(value);
        if (cleaned == null || cleaned.length() > limit) return null;
        return cleaned;
    }
}
