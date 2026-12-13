package com.sadafm.livecommunication.shared.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class LiveKitMetricsTest {

    @Test
    void seriesArePreRegisteredAndBounded() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        LiveKitMetrics metrics = new LiveKitMetrics(registry);

        // 27 webhook events (9 types x 3 outcomes) + 4 failure reasons + 2 gauges.
        assertEquals(33, registry.getMeters().size());

        metrics.webhookEvent("participant_joined", "handled");
        metrics.webhookEvent("egress_started", "ignored");
        metrics.webhookEvent("ingress_ended", "ignored");
        metrics.webhookEvent("something_new", "ignored");
        metrics.webhookEvent("room_finished", "not-an-outcome");
        metrics.webhookFailure("signature");
        metrics.webhookFailure("something-new");
        metrics.participantJoined();
        metrics.participantJoined();
        metrics.participantLeft();
        metrics.participantLeft();
        metrics.participantLeft();
        metrics.roomStarted();
        metrics.roomFinished();
        metrics.roomFinished();

        assertEquals(1.0, registry.get("sadafm.livekit.webhook.events")
                .tags("type", "participant_joined", "outcome", "handled").counter().count());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.events")
                .tags("type", "egress", "outcome", "ignored").counter().count());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.events")
                .tags("type", "ingress", "outcome", "ignored").counter().count());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.events")
                .tags("type", "other", "outcome", "ignored").counter().count());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.failures")
                .tag("reason", "signature").counter().count());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.failures")
                .tag("reason", "other").counter().count());
        // Gauges floor at zero: a lost or duplicated webhook cannot drive them negative.
        assertEquals(0.0, registry.get("sadafm.livekit.participants").gauge().value());
        assertEquals(0.0, registry.get("sadafm.livekit.rooms").gauge().value());
        // Unknown values never mint new series.
        assertEquals(33, registry.getMeters().size());
        assertNotNull(registry.find("sadafm.livekit.webhook.events")
                .tags("type", "track_published", "outcome", "handled").counter());
    }
}
