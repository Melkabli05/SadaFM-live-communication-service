package com.sadafm.livecommunication.stage.service;

import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.room.domain.Engagement.SeatMode;
import com.sadafm.livecommunication.stage.dto.request.NetworkModeRequest;
import com.sadafm.livecommunication.stage.dto.request.QueueJoinRequest;
import io.micronaut.core.annotation.Nullable;
import com.sadafm.livecommunication.stage.dto.response.StageResponse;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.validation.Validated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.Optional;
import java.util.UUID;

/** Stage seats, invitations, hand-raise queue, host promotions and demotions and low-bandwidth mode. */
@Validated
public interface StageService {

    /** Atomically takes a free seat (leaving the hand-raise queue) and upgrades publish rights (muted by default). */
    RoomSessionResponse claimStageSeat(@NonNull UUID roomId, @NonNull UUID userId);

    /** Steps down to the audience and frees the seat. The host keeps their seat. */
    void leaveStageSeat(@NonNull UUID roomId, @NonNull UUID userId);

    /**
     * Frees a user's seat and tells the room. Used when a user leaves the room or their grace lease expires.
     */
    void vacateSeat(@NonNull UUID roomId, @NonNull UUID userId);

    void raiseHand(@NonNull UUID roomId, @NonNull UUID userId, @Nullable QueueJoinRequest request);

    /** Requested seat mode of a queued user, if they are in the hand-raise queue. */
    Optional<SeatMode> queuedSeatMode(@NonNull UUID roomId, @NonNull UUID userId);

    void lowerHand(@NonNull UUID roomId, @NonNull UUID userId);

    /** Host or moderator: lowers another participant's raised hand. */
    void dismissHandRaise(@NonNull UUID roomId, @NonNull UUID moderatorId, @NonNull UUID targetUserId);

    /** Host or moderator: puts a user on the stage immediately (e.g., raised-hand approval). Starts muted by default. */
    void promoteToStage(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID targetUserId);

    /** Host or moderator: sends a pending stage invitation to a listener (rejected if full, on stage, or already invited). */
    void inviteToStage(@NonNull UUID roomId, @NonNull UUID moderatorId, @NonNull UUID targetUserId);

    /** Host or moderator: cancels a listener's pending stage invitation. */
    void cancelStageInvite(@NonNull UUID roomId, @NonNull UUID moderatorId, @NonNull UUID targetUserId);

    /** Invited listener: accepts the invitation and joins the stage muted by default. */
    RoomSessionResponse acceptStageInvite(@NonNull UUID roomId, @NonNull UUID userId);

    /** Invited listener: declines a pending stage invitation. */
    void declineStageInvite(@NonNull UUID roomId, @NonNull UUID userId);

    /** Host or moderator: mutes a speaker's microphone and revokes publish permission until unmuted. */
    void muteSpeaker(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID targetUserId);

    /** Host or moderator: unmutes a host-muted speaker and restores microphone publish permission. */
    void unmuteSpeaker(@NonNull UUID roomId, @NonNull UUID moderatorId, @NonNull UUID targetUserId);

    /** Host or moderator: steps a speaker down to the audience. */
    void demoteToListener(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID targetUserId);

    /** Host-only: grants or revokes moderator permissions for a participant in the room. */
    void setModerator(@NonNull UUID roomId, @NonNull UUID hostId, @NonNull UUID targetUserId, boolean moderator);

    /** Persists a seated speaker's self-mute preference across reconnects without revoking SFU publish rights. */
    void setSelfMuted(@NonNull UUID roomId, @NonNull UUID userId, boolean muted);

    /**
     * {@code LOW_BANDWIDTH} unsubscribes the user from their secondary tracks and remembers them; {@code OPTIMAL} restores
     * those (plus any the request lists).
     */
    void updateNetworkMode(@NonNull UUID roomId, @NonNull UUID userId, @Valid @NotNull NetworkModeRequest request);

    StageResponse getStage(@NonNull UUID roomId, @NonNull UUID userId);
}
