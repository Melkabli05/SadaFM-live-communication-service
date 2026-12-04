package com.sadafm.livecommunication.room.content;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.dto.request.EngagementRequests.SourceReference;
import org.junit.jupiter.api.Test;
import org.zalando.problem.ThrowableProblem;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EngagementSourceValidatorTest {
    private final EngagementSourceValidator validator = new EngagementSourceValidator();

    @Test
    void acceptsValidSourceReferences() {
        assertDoesNotThrow(() -> validator.validate(new SourceReference(ContentProvider.TATOEBA,
                "12345", "verified-owner", "CC BY 2.0 FR", null)));
        assertDoesNotThrow(() -> validator.validate(new SourceReference(ContentProvider.WIKIPEDIA,
                "A/B & C", null, null, "fr")));
        assertDoesNotThrow(() -> validator.validate(new SourceReference(ContentProvider.WIKIPEDIA,
                "Old client", null, null, null)));
        assertDoesNotThrow(() -> validator.validate(new SourceReference(ContentProvider.OPEN_TRIVIA_DB,
                null, null, null, null)));
        assertDoesNotThrow(() -> validator.validate(null));
    }

    @Test
    void rejectsMalformedSourceReferences() {
        assertThrows(ThrowableProblem.class, () -> validator.validate(new SourceReference(ContentProvider.TATOEBA,
                "123/../external", "owner", "CC BY 2.0 FR", null)));
        assertThrows(ThrowableProblem.class, () -> validator.validate(new SourceReference(ContentProvider.WIKIPEDIA,
                "  ", null, null, "en")));
        assertThrows(ThrowableProblem.class, () -> validator.validate(new SourceReference(ContentProvider.TATOEBA,
                "12345", "owner", "CC BY-NC 4.0", null)));
        assertThrows(ThrowableProblem.class, () -> validator.validate(new SourceReference(ContentProvider.WIKIPEDIA,
                "Example", null, null, "evil.example")));
    }
}
