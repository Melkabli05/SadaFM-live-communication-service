package com.sadafm.livecommunication;

import com.sadafm.livecommunication.support.ApiTestBase;
import com.sadafm.livecommunication.support.FakeAuth0;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.client.sse.SseClient;
import io.micronaut.http.sse.Event;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DPoP enforcement (RFC 9449) at the HTTP boundary: a valid bound token alone is worth nothing — every request needs a fresh
 * proof made for that method and URL with the key the token is bound to. Each negative test changes exactly one thing about a
 * request that would otherwise pass, so a failure names the check that broke.
 */
class SecurityApiTest extends ApiTestBase {

    private static final String ROOMS = "/api/v1/voice-rooms";
    private static final String FEED = "/api/v1/voice-rooms/feed";

    @Inject
    @Client("/")
    SseClient sse;

    /** The status a request gets, or the error status when the server rejects it. */
    private HttpStatus statusOf(HttpRequest<?> request) {
        try {
            return http.exchange(request).status();
        } catch (HttpClientResponseException e) {
            return e.getStatus();
        }
    }

    /** A request as the service would see it from a browser: DPoP token plus a proof for its method and URL. */
    private MutableHttpRequest<?> dpopRequest(String method, String url, String token, String proof) {
        return HttpRequest.create(HttpMethod.valueOf(method), url)
                .header(HttpHeaders.AUTHORIZATION, "DPoP " + token)
                .header("DPoP", proof);
    }

    private String proofFor(String method, String url, String token) {
        return FakeAuth0.dpopProofFor(method, url, token);
    }

    @Test
    void noTokenIsRejected() {
        // The empty Authorization header defeats DefaultBearerFilter, which would otherwise attach a valid proof to a bare GET.
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET(ROOMS).header(HttpHeaders.AUTHORIZATION, "")));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.POST(ROOMS, Map.of("title", "x", "targetLanguage", "en", "nativeLanguage", "ar"))));
    }

    @Test
    void garbageTokensAreRejected() {
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET(ROOMS).header(HttpHeaders.AUTHORIZATION, "DPoP not-a-jwt")));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET(ROOMS).bearerAuth("not-a-jwt")));
    }

    @Test
    void wrongAudienceAndExpiredTokensAreRejected() {
        String wrongAudience = FakeAuth0.sign(FakeAuth0.baseToken("auth0|" + id("alice"))
                .withAudience("https://someone.else")
                .withClaim(FakeAuth0.USER_ID_CLAIM, id("alice").toString()));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET(ROOMS).bearerAuth(wrongAudience)));

        String expired = FakeAuth0.sign(FakeAuth0.baseToken("auth0|" + id("alice"))
                .withClaim(FakeAuth0.USER_ID_CLAIM, id("alice").toString())
                .withExpiresAt(java.util.Date.from(Instant.now().minusSeconds(60))));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET(ROOMS).bearerAuth(expired)));
    }

    @Test
    void bearerTokenWithCnfButNoProofIsRejected() {
        // A bound token sent as Bearer is rejected outright (RFC 9449 section 7.2): the scheme must be DPoP and a proof must be present.
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET(ROOMS).bearerAuth(boundToken("alice"))));
    }

    @Test
    void boundTokenWithoutAUuidUserIdClaimIsRejected() {
        // The proof is valid and bound to this token, so DPoP passes — the rejection comes from the user-id claim validator.
        String token = FakeAuth0.signWithCnf(FakeAuth0.baseToken("auth0|x"), FakeAuth0.dpopKeyPair());
        String url = baseUrl() + ROOMS;
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token, proofFor("GET", url, token))));
    }

    @Test
    void validTokenAndProofPass() {
        assertEquals(HttpStatus.OK, statusOf(withDpop(HttpRequest.GET(ROOMS), "alice")));
    }

    @Test
    void proofWithWrongHtmIsRejected() {
        String token = boundToken("alice");
        String url = baseUrl() + ROOMS;
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token, proofFor("POST", url, token))));
    }

    @Test
    void proofWithWrongHtuIsRejected() {
        String token = boundToken("alice");
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", baseUrl() + ROOMS, token,
                proofFor("GET", "https://sadafm.example" + ROOMS, token))));
    }

    @Test
    void proofWithWrongAthIsRejected() {
        String url = baseUrl() + ROOMS;
        // The proof was minted for bob's token but is sent with alice's: ath does not match the token presented.
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, boundToken("alice"),
                proofFor("GET", url, boundToken("bob")))));
    }

    @Test
    void staleProofIsRejected() {
        String token = boundToken("alice");
        String url = baseUrl() + ROOMS;
        String stale = FakeAuth0.dpopProofFor("GET", url, token, FakeAuth0.dpopKeyPair(),
                Instant.now().minusSeconds(120).getEpochSecond(), "dpop+jwt");
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token, stale)));
    }

    @Test
    void reusedProofIsRejected() {
        String token = boundToken("alice");
        String url = baseUrl() + ROOMS;
        String proof = proofFor("GET", url, token);
        assertEquals(HttpStatus.OK, statusOf(dpopRequest("GET", url, token, proof)));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token, proof)));
    }

    @Test
    void proofSignedWithTheWrongKeyIsRejected() {
        String token = boundToken("alice");
        String url = baseUrl() + ROOMS;
        // Signed with a fresh key, so the proof's thumbprint does not match the token's cnf.jkt.
        String proof = FakeAuth0.dpopProofFor("GET", url, token, FakeAuth0.newEcKeyPair());
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token, proof)));
    }

    @Test
    void proofWithWrongTypIsRejected() {
        String token = boundToken("alice");
        String url = baseUrl() + ROOMS;
        String proof = FakeAuth0.dpopProofFor("GET", url, token, FakeAuth0.dpopKeyPair(),
                Instant.now().getEpochSecond(), "JWT");
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token, proof)));
    }

    @Test
    void unsignedProofIsRejected() {
        String token = boundToken("alice");
        String url = baseUrl() + ROOMS;
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", url, token,
                FakeAuth0.dpopProofUnsigned("GET", url, token))));
    }

    @Test
    void forwardedHostIsHonored() {
        // The browser signs the public URL; the proof passes when the request arrives carrying the forwarded host and proto...
        String token = boundToken("alice");
        String publicUrl = "https://sadafm.example" + ROOMS;
        String proof = proofFor("GET", publicUrl, token);
        HttpRequest<?> forwarded = dpopRequest("GET", baseUrl() + ROOMS, token, proof)
                .header("X-Forwarded-Host", "sadafm.example")
                .header("X-Forwarded-Proto", "https");
        assertEquals(HttpStatus.OK, statusOf(forwarded));
        // ...and the same proof fails without them, because the expected htu is then the local URL.
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(dpopRequest("GET", baseUrl() + ROOMS, token, proof)));
    }

    @Test
    void healthProbesStillPassWithoutAToken() {
        assertEquals(HttpStatus.OK, statusOf(HttpRequest.GET("/health").header(HttpHeaders.AUTHORIZATION, "")));
        assertEquals(HttpStatus.OK, statusOf(HttpRequest.GET("/health/liveness").header(HttpHeaders.AUTHORIZATION, "")));
    }

    @Test
    void feedStreamsWithAValidProof() {
        List<Map<String, Object>> received = new CopyOnWriteArrayList<>();
        Disposable subscription = Flux.from(sse.eventStream(withDpop(HttpRequest.GET(FEED), "alice"), MAP))
                .map(Event::getData)
                .subscribe(received::add);
        try {
            await("SNAPSHOT", 5_000, () -> received.stream().anyMatch(m -> "SNAPSHOT".equals(m.get("type"))));
            assertTrue(received.stream().anyMatch(m -> "SNAPSHOT".equals(m.get("type"))));
        } finally {
            subscription.dispose();
        }
    }

    @Test
    void feedWithoutAValidProofIsRejected() {
        var ex = assertThrows(HttpClientResponseException.class,
                () -> http.exchange(HttpRequest.GET(FEED).accept("text/event-stream").bearerAuth(boundToken("alice"))));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
    }
}
