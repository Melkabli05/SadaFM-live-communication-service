package com.sadafm.livecommunication.support;

import com.sadafm.livecommunication.repository.VoiceRoomRepository;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.BlockingHttpClient;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Shared plumbing for end-to-end tests: real PostgreSQL + Redis (Test Resources) and a fake LiveKit. Users are written as
 * names ("host", "alice"); {@link #id(String)} turns each into a stable UUID, which is what the API works with.
 */
@MicronautTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)   // a TestPropertyProvider needs it
public abstract class ApiTestBase implements TestPropertyProvider {

    protected static final Argument<Map<String, Object>> MAP = Argument.mapOf(String.class, Object.class);
    protected static final Argument<List<Map<String, Object>>> MAP_LIST = Argument.listOf(MAP);

    @Inject
    @Client("/")
    HttpClient httpClient;

    @Inject
    protected FakeLiveKitGateway gateway;

    @Inject
    protected EmbeddedServer embeddedServer;   // named so it does not hide HealthEndpointTest's own `server` field

    @Inject
    VoiceRoomRepository rooms;

    protected BlockingHttpClient http;

    @BeforeEach
    void setUpClient() {
        http = httpClient.toBlocking();
        gateway.reset();
        rooms.deleteAll();   // a host re-joins an active room instead of opening a second, so every test starts with none
    }

    // ---- identities -------------------------------------------------------------------------------

    public static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    protected static UUID uuid(String id) {
        return UUID.fromString(id);
    }

    protected static List<String> ids(String... names) {
        return java.util.Arrays.stream(names).map(n -> id(n).toString()).toList();
    }

    /** An Auth0-shaped access token (RS256, checked against the fake tenant's JWKS) for this user. */
    public static String token(String userName) {
        return FakeAuth0.tokenFor(id(userName));
    }

    /** The same, bound to the shared DPoP key (cnf.jkt) — the only kind of token the service accepts. */
    public static String boundToken(String userName) {
        return FakeAuth0.boundTokenFor(id(userName));
    }

    /** The server's own base URL, without a trailing slash: the URL DPoP proofs are made for. */
    protected String baseUrl() {
        String url = embeddedServer.getURL().toString();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /**
     * Attaches DPoP auth to a request: {@code Authorization: DPoP &lt;bound token&gt;} plus a fresh proof for its method and URL.
     * A fresh proof is minted per call, so every request has its own jti and iat (a replayed proof is rejected).
     */
    protected <T> MutableHttpRequest<T> withDpop(MutableHttpRequest<T> request, String userName) {
        return FakeAuth0.attachDpop(request, boundToken(userName), baseUrl());
    }

    /** Sends a request with DPoP auth and returns the response. */
    protected HttpResponse<?> sendWithDpop(MutableHttpRequest<?> request, String userName) {
        return http.exchange(withDpop(request, userName));
    }

    /** Points the service at the fake Auth0 tenant instead of a real one. */
    @Override
    public Map<String, String> getProperties() {
        return FakeAuth0.properties();
    }

    // ---- requests ---------------------------------------------------------------------------------

    protected String createRoom(String hostName, String title, Integer maxStageSeats) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("title", title, "targetLanguage", "en", "nativeLanguage", "ar"));
        if (maxStageSeats != null) {
            body.put("maxStageSeats", maxStageSeats);
        }
        return (String) createRoom(hostName, body).get("id");
    }

    /** Creates a room and returns its {@code room} part of the session; asserts the 201 and Location header. */
    protected Map<String, Object> createRoom(String hostName, Map<String, Object> body) {
        HttpResponse<Map<String, Object>> response = http.exchange(
                withDpop(HttpRequest.POST("/api/v1/voice-rooms", body), hostName), MAP);
        assertEquals(HttpStatus.CREATED, response.status());
        assertNotNull(response.header("Location"));
        @SuppressWarnings("unchecked")
        Map<String, Object> room = (Map<String, Object>) response.body().get("room");
        return room;
    }

    protected static String path(String roomId, String suffix) {
        return "/api/v1/voice-rooms/" + roomId + suffix;
    }

    protected Map<String, Object> post(String roomId, String suffix, String userName) {
        return http.retrieve(withDpop(HttpRequest.POST(path(roomId, suffix), ""), userName), MAP);
    }

    protected HttpResponse<?> postJson(String roomId, String suffix, String userName, Object body) {
        return http.exchange(withDpop(HttpRequest.POST(path(roomId, suffix), body), userName));
    }

    protected HttpResponse<?> send(HttpRequest<?> request) {
        return http.exchange(request);
    }

    protected HttpResponse<?> postEmpty(String roomId, String suffix, String userName) {
        return http.exchange(withDpop(HttpRequest.POST(path(roomId, suffix), ""), userName));
    }

    protected HttpResponse<?> delete(String roomId, String suffix, String userName) {
        return http.exchange(withDpop(HttpRequest.DELETE(path(roomId, suffix)), userName));
    }

    protected Map<String, Object> join(String roomId, String userName) {
        return post(roomId, "/participants/join", userName);
    }

    /** Seats a user on stage via host approval (listeners cannot claim seats directly). */
    protected void seatSpeaker(String roomId, String userName) {
        seatSpeaker(roomId, "host", userName);
    }

    protected void seatSpeaker(String roomId, String hostName, String userName) {
        join(roomId, userName);
        postEmpty(roomId, "/stage/promote/" + id(userName), hostName);
    }

    protected Map<String, Object> getStage(String roomId) {
        return http.retrieve(HttpRequest.GET(path(roomId, "/stage")), MAP);
    }

    protected Map<String, Object> getRoom(String roomId) {
        return http.retrieve(HttpRequest.GET(path(roomId, "")), MAP);
    }

    protected List<Map<String, Object>> getParticipants(String roomId) {
        return http.retrieve(HttpRequest.GET(path(roomId, "/participants")), MAP_LIST);
    }

    /** The rooms on one discovery page; {@code query} is e.g. {@code "?size=2"}. */
    protected List<Map<String, Object>> listRooms(String query) {
        Map<String, Object> page = http.retrieve(HttpRequest.GET("/api/v1/voice-rooms" + query), MAP);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) page.get("content");
        return content;
    }

    // ---- assertions -------------------------------------------------------------------------------

    /** @param code expected problem code, or null to only check status and content type */
    protected Map<String, Object> assertProblem(HttpStatus status, String code, Runnable call) {
        var ex = assertThrows(HttpClientResponseException.class, call::run);
        assertEquals(status, ex.getStatus());
        assertEquals("application/problem+json", ex.getResponse().getContentType().orElseThrow().toString());
        Map<String, Object> problem = ex.getResponse().getBody(MAP).orElseThrow();
        if (code != null) {
            assertEquals("urn:SadaFM:live-communication:problem:" + code, problem.get("type"), problem.toString());
        }
        assertEquals(status.getCode(), problem.get("status"));
        return problem;
    }

    /** Polls until the condition holds, failing after {@code timeoutMillis}. */
    protected static void await(String what, long timeoutMillis, BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for: " + what, e);
            }
        }
    }
}
