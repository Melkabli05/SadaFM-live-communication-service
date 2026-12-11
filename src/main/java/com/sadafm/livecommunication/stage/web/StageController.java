package com.sadafm.livecommunication.stage.web;

import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.room.domain.Engagement.SeatMode;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import com.sadafm.livecommunication.stage.dto.request.NetworkModeRequest;
import com.sadafm.livecommunication.stage.dto.request.QueueJoinRequest;
import com.sadafm.livecommunication.stage.dto.request.SelfMuteRequest;
import com.sadafm.livecommunication.stage.dto.response.StageResponse;
import com.sadafm.livecommunication.stage.service.StageService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.validation.Validated;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Controller("/api/v1/voice-rooms/{roomId}/stage")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@Validated
@RequiredArgsConstructor
class StageController {
    private final StageService stage;
    private final EngagementService engagement;

    @Get
    StageResponse getStage(UUID roomId, @CurrentUser UUID userId) {
        return stage.getStage(roomId, userId);
    }

    @Post("/join")
    RoomSessionResponse claimStageSeat(UUID roomId, @CurrentUser UUID userId) {
        return stage.claimStageSeat(roomId, userId);
    }

    @Post("/leave")
    @Status(HttpStatus.NO_CONTENT)
    void leaveStageSeat(UUID roomId, @CurrentUser UUID userId) {
        stage.leaveStageSeat(roomId, userId);
    }

    @Post("/raise-hand")
    @Status(HttpStatus.ACCEPTED)
    void raiseHand(UUID roomId, @CurrentUser UUID userId,
                   @Body @Nullable @Valid QueueJoinRequest request) {
        stage.raiseHand(roomId, userId, request);
    }

    @Delete("/raise-hand")
    @Status(HttpStatus.NO_CONTENT)
    void lowerHand(UUID roomId, @CurrentUser UUID userId) {
        stage.lowerHand(roomId, userId);
    }

    /** Host or moderator lowers another participant's raised hand. */
    @Delete("/raise-hand/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void dismissHandRaise(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.dismissHandRaise(roomId, userId, targetUserId);
    }

    /** Host or moderator puts a user on the stage immediately (e.g., raised-hand approval). */
    @Post("/promote/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void promoteToStage(UUID roomId, UUID targetUserId, @CurrentUser UUID userId,
                        @Body @Nullable @Valid EngagementRequests.Promotion request) {
        // No explicit mode: honour the mode the user queued for.
        SeatMode mode = request != null ? request.mode()
                : stage.queuedSeatMode(roomId, targetUserId).orElse(SeatMode.STANDARD);
        if (mode == SeatMode.MICRO_MIC) {
            engagement.promoteMicroMic(roomId, userId, targetUserId);
        } else {
            stage.promoteToStage(roomId, userId, targetUserId);
        }
    }

    /** Host or moderator invites a listener to join the stage (requires explicit acceptance). */
    @Post("/invite/{targetUserId}")
    @Status(HttpStatus.ACCEPTED)
    void inviteToStage(UUID roomId, UUID targetUserId, @CurrentUser UUID userId,
                        @Body @Nullable @Valid EngagementRequests.Note request) {
        if (request == null) {
            stage.inviteToStage(roomId, userId, targetUserId);
        } else {
            engagement.invite(roomId, userId, targetUserId, request);
        }
    }

    /** Host or moderator cancels a listener's pending stage invitation. */
    @Delete("/invite/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void cancelStageInvite(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.cancelStageInvite(roomId, userId, targetUserId);
    }

    /** Invited listener accepts a pending stage invitation and joins the stage muted by default. */
    @Post("/invite/accept")
    RoomSessionResponse acceptStageInvite(UUID roomId, @CurrentUser UUID userId) {
        return stage.acceptStageInvite(roomId, userId);
    }

    /** Invited listener declines a pending stage invitation. */
    @Post("/invite/decline")
    @Status(HttpStatus.NO_CONTENT)
    void declineStageInvite(UUID roomId, @CurrentUser UUID userId) {
        stage.declineStageInvite(roomId, userId);
    }

    /** Host or moderator mutes a speaker's microphone. */
    @Post("/mute/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void muteSpeaker(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.muteSpeaker(roomId, userId, targetUserId);
    }

    /** Host or moderator unmutes a host-muted speaker's microphone. */
    @Delete("/mute/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void unmuteSpeaker(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.unmuteSpeaker(roomId, userId, targetUserId);
    }

    /** Host or moderator steps a speaker down to the audience. */
    @Post("/demote/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void demoteToListener(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.demoteToListener(roomId, userId, targetUserId);
    }

    /** Host promotes a participant to moderator. */
    @Post("/moderator/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void grantModerator(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.setModerator(roomId, userId, targetUserId, true);
    }

    /** Host revokes moderator status from a participant. */
    @Delete("/moderator/{targetUserId}")
    @Status(HttpStatus.NO_CONTENT)
    void revokeModerator(UUID roomId, UUID targetUserId, @CurrentUser UUID userId) {
        stage.setModerator(roomId, userId, targetUserId, false);
    }

    @Post("/network-mode")
    @Status(HttpStatus.NO_CONTENT)
    void updateNetworkMode(UUID roomId, @CurrentUser UUID userId, @Body @Valid NetworkModeRequest request) {
        stage.updateNetworkMode(roomId, userId, request);
    }

    @Put("/self-mute")
    @Status(HttpStatus.NO_CONTENT)
    void updateSelfMute(UUID roomId, @CurrentUser UUID userId, @Body @Valid SelfMuteRequest request) {
        stage.setSelfMuted(roomId, userId, request.muted());
    }
}
