package com.sadafm.livecommunication.chat.domain;

/** What happens in a room's chat that everyone in the room needs to see at once. */
public enum ChatEventType {
    COMMENT_POSTED,
    COMMENT_DELETED,
    /** Someone chose, changed or took back their reaction to a comment. */
    COMMENT_REACTED,
    /** The host pinned a comment. */
    COMMENT_PINNED,
    /** The host unpinned a comment. */
    COMMENT_UNPINNED,
    /** The person a correction was suggested to accepted or dismissed it; the event carries the new status. */
    CORRECTION_RESOLVED,
    /** The host muted someone in the chat: they may keep listening and speaking, but cannot comment. */
    CHAT_MUTED,
    CHAT_UNMUTED,
    /** The host pinned a topic, or cleared it (no {@code topic} in the event). */
    TOPIC_CHANGED
}
