package com.sadafm.livecommunication.shared.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TextSanitizerTest {

    @Test
    void cleansAndValidatesSingleLineTextAgainstItsLimit() {
        assertEquals("Hello", TextSanitizer.cleanSingleLineWithinLimit("  Hello\n", 5));
        assertNull(TextSanitizer.cleanSingleLineWithinLimit("   ", 5));
        assertNull(TextSanitizer.cleanSingleLineWithinLimit("Hello!", 5));
        assertNull(TextSanitizer.cleanSingleLineWithinLimit(null, 5));
    }

    @Test
    void stripsAndTruncatesOptionalText() {
        assertEquals("Room ti", TextSanitizer.stripToLength("  Room title  ", 7));
        assertEquals("A", TextSanitizer.stripToLength("A😀B", 2));
        assertNull(TextSanitizer.stripToLength("  ", 7));
        assertNull(TextSanitizer.stripToLength(null, 7));
    }

    @Test
    void rejectsNegativeLimits() {
        assertThrows(IllegalArgumentException.class, () -> TextSanitizer.cleanSingleLineWithinLimit("text", -1));
        assertThrows(IllegalArgumentException.class, () -> TextSanitizer.stripToLength("text", -1));
    }
}
