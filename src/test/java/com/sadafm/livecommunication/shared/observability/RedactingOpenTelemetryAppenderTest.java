package com.sadafm.livecommunication.shared.observability;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RedactingOpenTelemetryAppenderTest {

    @Test
    void masksIdentifiersUrlsAndQuotedValues() {
        String redacted = RedactingOpenTelemetryAppender.redact(
                "Room 123e4567-e89b-12d3-a456-426614174000 -> 123e4567-e89b-12d3-a456-426614174001 failed"
                        + " for auth0|64f000000000000000000000 at https://sadafm.com/api/v1/users/123e4567-e89b-12d3-a456-426614174000"
                        + " mail someone@example.com key 'users_username_key' value 'alice'");

        assertFalse(redacted.contains("123e4567"));
        assertFalse(redacted.contains("auth0|"));
        assertFalse(redacted.contains("sadafm.com"));
        assertFalse(redacted.contains("someone@example.com"));
        assertFalse(redacted.contains("alice"));
        assertEquals("Room [uuid] -> [uuid] failed for [subject] at [url] mail [email] key '?' value '?'",
                redacted);
    }

    @Test
    void keepsOrdinaryMessagesReadable() {
        assertEquals("Closed inactive room after grace lease",
                RedactingOpenTelemetryAppender.redact(
                        "Closed inactive room after grace lease"));
        assertEquals("", RedactingOpenTelemetryAppender.redact(null));
    }
}
