package com.sadafm.livecommunication.notification.domain;

/** Persistent notification types dispatched to {@code user-service}. */
public enum NotificationType {
    HOST_WENT_LIVE,
    ROOM_DIRECT_INVITE,
    COMMENT_MENTION,
    COMMENT_REPLY
}
