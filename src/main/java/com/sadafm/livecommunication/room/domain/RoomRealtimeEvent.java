package com.sadafm.livecommunication.room.domain;

import com.sadafm.livecommunication.chat.domain.ReactionBurst;
import com.sadafm.livecommunication.participant.domain.ParticipantProfileUpdate;
import com.sadafm.livecommunication.presence.domain.PresenceChange;
import com.sadafm.livecommunication.stage.domain.StageState;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A small update pushed to everyone in the room over LiveKit's data channel. It carries the state it changed, so clients apply
 * it in memory instead of refetching.
 *
 * @param targetUserId        the user the event is about, if any
 * @param stage               the stage after the change, for events that change it
 * @param presence            who came and went, for {@code PRESENCE_CHANGED}
 * @param reactions           what people reacted with, for {@code REACTIONS}
 * @param settings            the room's title, topic and seats, for {@code ROOM_UPDATED}
 * @param profileUpdate       the participant's updated profile, for {@code PARTICIPANT_PROFILE_UPDATED}
 * @param commentId           the comment ID for {@code COMMENT_PINNED} and {@code COMMENT_UNPINNED} events
 * @param expiresAt           when a grace lease expires, for {@code SPEAKER_RECONNECTING} and {@code HOST_RECONNECTING}
 */
@Serdeable
public record RoomRealtimeEvent(RoomEventType type, UUID roomId, @Nullable UUID targetUserId, Instant timestamp,
                                @Nullable StageState stage, @Nullable PresenceChange presence,
                                @Nullable List<ReactionBurst> reactions, @Nullable RoomSettings settings,
                                @Nullable ParticipantProfileUpdate profileUpdate, @Nullable String commentId,
                                @Nullable Instant expiresAt,
                                @Nullable Engagement.Update engagement) {

    public RoomRealtimeEvent(RoomEventType type, UUID roomId, @Nullable UUID targetUserId, Instant timestamp,
                             @Nullable StageState stage, @Nullable PresenceChange presence,
                             @Nullable List<ReactionBurst> reactions, @Nullable RoomSettings settings,
                             @Nullable ParticipantProfileUpdate profileUpdate, @Nullable String commentId,
                             @Nullable Instant expiresAt) {
        this(type, roomId, targetUserId, timestamp, stage, presence, reactions, settings, profileUpdate, commentId, expiresAt, null);
    }

    public RoomRealtimeEvent(RoomEventType type, UUID roomId, @Nullable UUID targetUserId, Instant timestamp,
                             @Nullable StageState stage, @Nullable PresenceChange presence,
                             @Nullable List<ReactionBurst> reactions, @Nullable RoomSettings settings,
                             @Nullable ParticipantProfileUpdate profileUpdate, @Nullable String commentId) {
        this(type, roomId, targetUserId, timestamp, stage, presence, reactions, settings, profileUpdate, commentId, null, null);
    }
}