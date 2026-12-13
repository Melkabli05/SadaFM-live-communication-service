package com.sadafm.livecommunication.shared.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class BusinessMetricsTest {

    @Test
    void countersArePreRegisteredAndBounded() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetrics metrics = new BusinessMetrics(registry);

        // 1 room created + 3 join positions + 2 quiz scopes
        // + 12 notification dispatches + 14 DPoP reasons.
        assertEquals(32, registry.getMeters().size());

        metrics.roomCreated();
        metrics.roomJoined("on_stage");
        metrics.roomJoined("somewhere-new");
        metrics.quizCompleted("question");
        metrics.quizCompleted("chain");
        metrics.notificationDispatched("HOST_WENT_LIVE", "sent");
        metrics.notificationDispatched("NOT_A_TYPE", "sent");
        metrics.notificationDispatched("COMMENT_MENTION", "failed");
        metrics.dpopRejection("htu");
        metrics.dpopRejection("something-new");

        assertEquals(1.0, registry.get("sadafm.rooms.created").counter().count());
        assertEquals(1.0, registry.get("sadafm.room.joins").tag("position", "on_stage").counter().count());
        assertEquals(1.0, registry.get("sadafm.quiz.completed").tag("scope", "question").counter().count());
        assertEquals(1.0, registry.get("sadafm.quiz.completed").tag("scope", "chain").counter().count());
        assertEquals(1.0, registry.get("sadafm.notifications.dispatched")
                .tags("type", "host_went_live", "outcome", "sent").counter().count());
        assertEquals(1.0, registry.get("sadafm.notifications.dispatched")
                .tags("type", "comment_mention", "outcome", "failed").counter().count());
        assertEquals(1.0, registry.get("sadafm.dpop.rejections").tag("reason", "htu").counter().count());
        assertEquals(1.0, registry.get("sadafm.dpop.rejections").tag("reason", "other").counter().count());
        // Unknown values never mint new series.
        assertEquals(32, registry.getMeters().size());
        assertNotNull(registry.find("sadafm.dpop.rejections").tag("reason", "jti").counter());
    }
}
