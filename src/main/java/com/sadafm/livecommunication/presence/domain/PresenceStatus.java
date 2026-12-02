package com.sadafm.livecommunication.presence.domain;

public enum PresenceStatus {
    ACTIVE,
    /** Disconnected from the media server but still holding a stage seat under a grace lease. */
    RECONNECTING
}
