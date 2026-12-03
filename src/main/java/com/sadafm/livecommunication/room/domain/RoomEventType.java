package com.sadafm.livecommunication.room.domain;

/** Things that happen in a room that every client's UI needs to know about right away. */
public enum RoomEventType {
    /** Seats changed (someone took, left or lost a seat, or was promoted). Carries the new stage. */
    STAGE_UPDATED,
    /** Host or moderator sent a stage invitation to a listener. Carries targetUserId and updated stage. */
    STAGE_INVITED,
    ACTIVITY_UPDATED,
    ACTIVITY_REVEALED,
    ACTIVITY_CLEARED,
    POLL_OPENED,
    POLL_UPDATED,
    POLL_CLOSED,
    MIC_INVITE,
    MIC_INVITE_DECLINED,
    MICRO_MIC_UPDATED,
    /** An invited listener declined their pending stage invitation. Carries targetUserId and updated stage. */
    STAGE_INVITE_DECLINED,
    /** A pending stage invitation was cancelled (by moderator, stage filling, or user leaving). Carries targetUserId and updated stage. */
    STAGE_INVITE_CANCELLED,
    /** A pending stage invitation expired after its TTL elapsed. Carries targetUserId and updated stage. */
    STAGE_INVITE_EXPIRED,
    HAND_RAISED,
    HAND_LOWERED,
    /** Host or moderator approved a listener's raised hand to join the stage. Delivered via targeted LiveKit data. */
    HAND_RAISE_APPROVED,
    /** A speaker's media dropped; their seat is held for the grace lease. */
    SPEAKER_RECONNECTING,
    SPEAKER_RECONNECTED,
    PRESENCE_CHANGED,
    /** The host changed the title, topic or seats. Carries the new settings. */
    ROOM_UPDATED,
    /** Reactions people sent in the last moment, batched into one message. */
    REACTIONS,
    /** A participant updated their profile (picture). Carries the participant profile update. */
    PARTICIPANT_PROFILE_UPDATED,
    /** A comment was pinned. Carries the comment ID. */
    COMMENT_PINNED,
    /** A comment was unpinned. Carries the comment ID. */
    COMMENT_UNPINNED,
    /** The host's media dropped; a grace lease is active before succession or closure. */
    HOST_RECONNECTING,
    /** The host reconnected before the grace lease expired. */
    HOST_RECONNECTED,
    /** Host role was automatically transferred to the longest-seated speaker. */
    HOST_TRANSFERRED,
    /** Solo room inactivity warning: host must tap Stay Live before the countdown expires. */
    ROOM_IDLE_WARNING,
    /** Host appointed a participant as a room moderator. Carries targetUserId. */
    MODERATOR_ASSIGNED,
    /** Host revoked moderator authority from a participant. Carries targetUserId. */
    MODERATOR_REVOKED,
    /** Host grace lease expired with no moderator to succeed; room is closing. */
    ROOM_CLOSED_HOST_ABSENT,
    /** Host or moderator muted a speaker's microphone. Carries targetUserId and updated stage. */
    SPEAKER_MUTED,
    /** Host or moderator unmuted a speaker's microphone. Carries targetUserId and updated stage. */
    SPEAKER_UNMUTED,
}