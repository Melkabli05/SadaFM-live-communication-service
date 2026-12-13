package com.sadafm.livecommunication.media.service.impl;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.sadafm.livecommunication.shared.observability.LiveKitMetrics;
import io.livekit.server.WebhookReceiver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.zalando.problem.ThrowableProblem;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LiveKitWebhookServiceImplTest {
    private static final String API_KEY = "webhook-test-key";
    private static final String API_SECRET = "webhook-test-secret";

    @Test
    void invalidAuthorizationIsReportedAsUnauthorized() {
        var registry = new SimpleMeterRegistry();
        var service = new LiveKitWebhookServiceImpl(new WebhookReceiver(API_KEY, API_SECRET), null, null,
                new LiveKitMetrics(registry));

        ThrowableProblem problem = assertThrows(ThrowableProblem.class,
                () -> service.handle("{}", "invalid-token"));

        assertEquals(401, problem.getStatus().getStatusCode());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.failures")
                .tag("reason", "signature").counter().count());
    }

    @Test
    void malformedSignedPayloadIsReportedAsBadRequest() throws Exception {
        String body = "{";
        var registry = new SimpleMeterRegistry();
        var service = new LiveKitWebhookServiceImpl(new WebhookReceiver(API_KEY, API_SECRET), null, null,
                new LiveKitMetrics(registry));

        ThrowableProblem problem = assertThrows(ThrowableProblem.class,
                () -> service.handle(body, authorizationFor(body)));

        assertEquals(400, problem.getStatus().getStatusCode());
        assertEquals(1.0, registry.get("sadafm.livekit.webhook.failures")
                .tag("reason", "parse").counter().count());
    }

    private static LiveKitWebhookServiceImpl service() {
        return new LiveKitWebhookServiceImpl(new WebhookReceiver(API_KEY, API_SECRET), null, null,
                new LiveKitMetrics(new SimpleMeterRegistry()));
    }

    private static String authorizationFor(String body) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
        String hash = Base64.getEncoder().encodeToString(digest);
        return JWT.create()
                .withIssuer(API_KEY)
                .withExpiresAt(Date.from(Instant.now().plusSeconds(60)))
                .withClaim("sha256", hash)
                .sign(Algorithm.HMAC256(API_SECRET));
    }
}
