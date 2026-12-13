# live-communication-service

Real-time **voice rooms** for [SadaFM](https://sadafm.com): room lifecycle, stage (speakers + hand-raise queue), presence, grace leases
and low-bandwidth mode.
Java 25 · Micronaut 5 · PostgreSQL · Redis · LiveKit.

Live at https://live-communication-service.onrender.com (health: `GET /health/liveness`).

The other SadaFM repos: [SadaFM-frontend](https://github.com/Melkabli05/SadaFM-frontend) (Angular client, deployed to sadafm.com) and [SadaFM-user-service](https://github.com/Melkabli05/SadaFM-user-service) (profiles, matchmaking, follows and blocks).


## Frontend

The Angular client lives in its own repository: [Melkabli05/SadaFM-frontend](https://github.com/Melkabli05/SadaFM-frontend). It talks to this service over `/api`
(the relative path; in production Vercel rewrites `/api/*` to this service) and does not depend on this repository's source.

## Project structure

```
src/main/java/com/sadafm/livecommunication/
├── LiveCommunicationApplication.java
├── room/          room lifecycle, settings, host, feed: web/, dto/, domain/, service/ (+ impl/), repository/ (JDBC + Redis stats), event/
├── participant/   join/leave, roster, roles, user events: web/, dto/, domain/, service/ (+ impl/), repository/
├── stage/         speakers, hand-raise queue, invites, moderation: web/, dto/, domain/, service/ (+ impl/), repository/, event/
├── chat/          comments, pinned topic, reactions: web/, dto/, domain/, service/ (+ impl/), repository/
├── presence/      online status, grace leases and their Redis expiry listener: domain/, repository/, event/
├── media/         LiveKit gateway (integration/), webhook (web/, service/), LiveKitConfig (config/)
├── notification/  room notifications to the user service: domain/, service/ (+ impl/), integration/
└── shared/        config/ (properties, ProblemType, text validation), security/ (CurrentUser), redis/ (RedisRepository, LuaScript)
src/main/resources/  application.yml (+ cloud, quic), db/migration/, lua/
```

## Running locally

`./gradlew run` starts the service with the default configuration; Micronaut Test Resources starts PostgreSQL and Redis in Docker for it. It needs the
Auth0 tenant that issues the tokens and a LiveKit project:

```bash
export AUTH0_DOMAIN=your-tenant.eu.auth0.com      # your Auth0 tenant, without https://
export AUTH0_AUDIENCE=https://api.jtalk.app   # the Auth0 API identifier (the same one the user service uses; it still carries the old JTalk name — renaming it is a separate migration, and the token's audience must match it exactly)
export LIVEKIT_URL=wss://...    # your LiveKit Cloud project (or a self-hosted server)
export LIVEKIT_API_KEY=...
export LIVEKIT_API_SECRET=...
# Local sign-in needs the dev profile: strict DPoP in application.yml only allows
# production origins, so proofs signed for http://localhost:4200 are rejected.
# application-dev.yml adds the local dev origins and turns DPoP on, matching production.
MICRONAUT_ENVIRONMENTS=dev ./gradlew run
```

## Running against the hosted services (`cloud` profile)

`src/main/resources/application-cloud.yml` points the service at hosted free-tier databases, hardcoded on purpose: PostgreSQL on Neon
(the app uses Neon's pooler; Flyway migrates over the direct endpoint) and Redis on Upstash. The Docker image runs with this profile.
Security stays on, so it also needs the JWT secret and the LiveKit project:

```bash
export MICRONAUT_ENVIRONMENTS=cloud AUTH0_DOMAIN=... AUTH0_AUDIENCE=... LIVEKIT_URL=wss://... LIVEKIT_API_KEY=... LIVEKIT_API_SECRET=...
./gradlew run
```

### What the media server enforces

A client can be modified, so the rights in the LiveKit token and in the permission update are what count, not the app's buttons. A listener's token has
`canPublish: false`, so unmuting in a custom client sends nothing the server accepts. A speaker's is limited to the `microphone` source (no camera or
screen share into an audio room). Nobody may write to the data channel (`canPublishData: false`), so only this service can send a room event, and the
frontend also ignores any data message that names a sender. The token lives 2 minutes (`livekit.token-ttl`): it is used within seconds, so a copy taken
from the page is soon useless, and "Reconnect audio" asks the backend for a fresh one. Every host action is checked against the room's host in the
database on each call, and the caller is taken from the verified token, never from the request body.

### Deploying on Render

The `Dockerfile` is what Render builds ([Render: Docker](https://render.com/docs/docker)). The environment is chosen outside the code, by the image's
`MICRONAUT_ENVIRONMENTS=cloud` (Micronaut reads it, or `-Dmicronaut.environments=...`), and the service binds the port Render gives it in `PORT`
(10000 by default, on all interfaces: [Render: web services](https://render.com/docs/web-services)); locally it is 8080.

- **With the Blueprint** (`render.yaml`): in Render, New > Blueprint and pick this repository. Render asks for the two LiveKit secrets
  (`LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET`); the Auth0 tenant and audience, `LIVEKIT_URL` and the health check (`/health/liveness`) are set for you.
- **By hand:** New > Web Service, language **Docker**, then set `AUTH0_DOMAIN`, `AUTH0_AUDIENCE` and the three LiveKit variables and the health check path `/health/liveness`.

On the free plan the service sleeps when idle and takes a moment to wake.

**CORS.** A frontend on another origin may call the API (preflights carry no token and are answered). Any origin is allowed until
`CORS_ALLOWED_ORIGINS` (a regular expression, e.g. `https://app\.example\.com|http://localhost:4200`) narrows it.

Two things to know. The repository is public, so those database credentials are public: rotate them in the Neon and Upstash consoles
if they are ever misused. And behind a corporate TLS-inspection proxy (Zscaler and the like) the connection to Upstash can fail with
`PKIX path building failed`; that is the proxy's certificate, not the service: run from another network, or add the proxy's root CA to
the JVM truststore.

## Architecture

Package-by-feature (see *Project structure*). Each feature package holds its own layers:

```
<feature>
├── web            HTTP endpoints (package-private, @Secured)       -> service
├── dto            request/response records and MapStruct mappers
├── service        public contracts (+ impl/, package-private)       -> repository / integration
├── repository     PostgreSQL (Micronaut Data JDBC) and Redis (Lettuce + Lua)
├── domain         entities, enums and plain models
└── event          events published for other features
```

`ArchitectureTest` enforces it: every class lives in a feature or in `shared`; `shared` depends on no feature; a feature never reaches
into another feature's `web` or `service.impl`; within a feature the layering is web -> service -> repository / integration -> domain,
never upwards; controllers and implementations are package-private. The Redis repositories share key names and Lua scripts across
`room`, `participant`, `stage`, `chat` and `presence`, so those repositories are still public and used across features.

Persistent room metadata (PostgreSQL) is kept separate from ephemeral real-time state (Redis).

Tooling: **Lombok** removes constructor and logger boilerplate (`@RequiredArgsConstructor`, `@Slf4j`); **MapStruct**
generates the domain-to-DTO mappers, and a DTO field with no source fails the build. Processor order in
`build.gradle.kts` matters (Lombok, then MapStruct, then Micronaut's processors).

The service boundaries:

| Service | Responsibility |
|---|---|
| `VoiceRoomService` | Create / update / close rooms, active-room validation (`getRequiredActiveRoom`), keyset-paginated discovery |
| `ParticipantService` | Join (as a listener, or restoring a seat), leave, host kick, the 30 s grace lease, presence (driven by LiveKit webhooks) and list |
| `StageService` | Claim / leave a seat, hand-raise queue, host promote / demote, low-bandwidth mode |
| `LiveKitGateway` | Rooms, signed tokens, permissions, subscriptions, kicks, data messages |

Services take and return the API DTOs, are `@Validated` at the interface, and use **UUID** user ids.

**Where a rule lives:** a *permission* ("only the host may...", "a kicked user may not return")
is a validator method that works on an already-loaded room, so it is unit-testable and never calls a service. An
*outcome only Redis can decide atomically* (stage full, already on stage) stays in the service that runs the Lua script,
because checking it first would reintroduce the race the script exists to prevent. A rule about *what a user is in a
room* is on `VoiceRoom` (`roleOf`). The rule "when a seat frees up, promote the next raised hand and tell the room" is
`StageService.vacateSeat`, used by leaving the stage, leaving the room and an expired grace lease alike.

Conventions the code follows (and `LiveKitGatewayImplTest` pins down):
- **LiveKit calls go through one gateway.** The SDK returns a Retrofit `Call` that sends nothing until executed, so
  every call is executed there, a failure is decoded with `ServerError` into a 502 problem carrying LiveKit's own code
  and message, and a 404 means "nothing to do". The test runs the real gateway against an in-process server and checks
  each request's path, payload and signing grant.
- **No network I/O inside a database transaction.** Closing a room is `@Transactional` around the write only; Redis
  cleanup and the LiveKit room delete run in `@TransactionalEventListener`s after the commit.
- **One place for API errors** (`ProblemType`), no custom exception classes.

## Features

| Feature | How it works |
|---|---|
| **Stage** | The host is seated when the room is created (seats include the host, 2-12). Anyone can take a free seat (`stage/join`), or raise a hand and wait; the host can promote or demote. Atomic Lua scripts claim a seat and release-and-promote (one call frees a seat and seats the next hand-raiser); they run by SHA and fall back to sending the source after a Redis restart. |
| **30 s grace lease** | LiveKit `participant_left` for a seated speaker creates a Redis key with a TTL instead of freeing the seat. Rejoining (or `participant_joined`) cancels it. When it expires, Redis emits a keyspace event; `LeaseExpirationListener` calls `ParticipantService.handleDisconnectLeaseExpired`, which frees the seat and promotes the next hand-raiser. The host's seat is never reclaimed. The participant list shows `RECONNECTING` meanwhile. |
| **Real-time room events** | Clients do not have to poll. When something changes, the server broadcasts a small JSON event to everyone in the room over LiveKit's reliable data channel (topic `room-events`), carrying the state it changed so clients apply it instead of refetching: `STAGE_UPDATED`, `HAND_RAISED` and `HAND_LOWERED` (with the new stage and the user), `PRESENCE_CHANGED` (the head count and who joined and left, batched every `voice-room.presence-batch` (2 s)), `ROOM_UPDATED` (the host's new title, topic and seats), `SPEAKER_RECONNECTING` / `SPEAKER_RECONNECTED` (a speaker's media dropped / came back within the grace lease), and `REACTIONS` (what people reacted with in the last `voice-room.reaction-batch` (300 ms), as a list of `{userId, reaction}`; reactions are never stored, and the throttle is in memory so a refused reaction costs no Redis command). The room's chat has a topic of its own, `room-chat`, so a burst of comments never queues behind a stage change: `COMMENT_POSTED` (carrying the comment), `COMMENT_DELETED`, `COMMENT_REACTED` (who reacted to which comment, with what they now react with and what it replaced, so clients move the counts), `CHAT_MUTED` / `CHAT_UNMUTED` (with the person) and `TOPIC_CHANGED` (with the topic, or none when it was cleared). A client reads the room, `stage` and `participants` once after its data channel is up (so nothing after is missed), and again only when that link comes back after a break. Delivery is best effort: a failed broadcast is logged and never fails the request that caused it. |
| **Webhooks** | `POST /webhooks/livekit`, signature verified with the LiveKit SDK. Events handled: `participant_left`, `participant_joined`; they also decide who is present (there is no heartbeat). LiveKit does not guarantee webhook delivery (it retries, then gives up). |
| **Low-bandwidth mode** | `stage/network-mode`: `LOW_BANDWIDTH` unsubscribes the user from the secondary tracks they list and remembers them; `OPTIMAL` restores them (plus any the request lists). The client decides when it is struggling; nothing to prune means no call to LiveKit. |

## Performance

### Runtime metrics

Micrometer records HTTP server/client request counts and p50/p95 timings, JVM/CPU measurements, JDBC activity and Hikari pool gauges, plus
bounded business counters (`sadafm.rooms.created`, `sadafm.room.joins` by position, `sadafm.quiz.completed` by scope,
`sadafm.notifications.dispatched` by type and outcome, `sadafm.dpop.rejections` by reason; 32 series, never labelled by user, room, or
language). Values are process-local and reset when a free Render instance sleeps or restarts. `/metrics` is disabled by default. For a short
diagnostic window, set `METRICS_ENDPOINT_ENABLED=true` in Render; the sensitive endpoint requires a valid bearer token, but access is not
admin-only, so turn it off afterwards. Use the Neon and Upstash dashboards for project CU-hours, Redis command count, and bandwidth; those
quotas cannot be inferred reliably from API request counts.

Metrics, traces, and logs export over OTLP to Grafana Cloud, opt-in per signal and off by default, the same setup as user-service. In
Grafana Cloud, open your stack's **Configure** page in the OpenTelemetry tile and use its OTLP endpoint, protocol, and header values. Set
these in the Render service environment:

1. `OTEL_EXPORTER_OTLP_ENDPOINT`: the base endpoint from Grafana, including `/otlp` and without a signal path such as `/v1/traces`.
   Do not add a trailing slash: `.../otlp/` produces `//v1/metrics` and metrics export fails.
2. `OTEL_EXPORTER_OTLP_HEADERS`: the `Authorization` header value provided by Grafana. Keep it in Render as a secret; do not commit it.
3. Set `OTEL_EXPORTER_OTLP_PROTOCOL` to `http/protobuf`.
4. Set `METRICS_OTLP_ENABLED` to `true` for metrics, `OTEL_TRACES_EXPORTER` to `otlp` for traces, and `OTEL_LOGS_EXPORTER` to `otlp`
   for logs. Each signal is independent.

The same base endpoint serves all three signals: the metrics registry adds `/v1/metrics`, the OpenTelemetry SDK adds `/v1/traces` and
`/v1/logs`. The service name defaults to `live-communication-service` (`OTEL_SERVICE_NAME`), `OTEL_DEPLOYMENT_ENVIRONMENT` defaults to
`development` and Render sets it to `production`, metrics export every `METRICS_OTLP_STEP` (default `PT1M`), and traces are sampled at
`OTEL_TRACES_SAMPLER_ARG` (default `0.1`, parent-based). Micronaut instruments HTTP server/client requests and JDBC queries; health probes
are excluded from tracing. There is no Micronaut tracing module for Redis, so Redis shows up as Lettuce command-latency metrics (Micrometer
is on the classpath), not as spans. Logs are JSON Lines on the console with trace/span IDs when a sampled trace is active; the OTLP copy
is redacted first (UUIDs, URLs, and tokens masked, throwables reduced to a class name), and chat content, room titles, and display names
are never logged. Notification dispatch counters here measure the call to user-service; persistence and FCM delivery are counted there.

Measured, not guessed. The database was benchmarked with `EXPLAIN (ANALYZE, BUFFERS)` on 300k rooms, 1.5k of them live (`perf/` reproduces it), and
every hot request is counted by `PerformanceBudgetTest`: Redis **round trips** (what a request waits on over a network; commands sent together share
one) and SQL statements. A regression fails a test instead of showing up as latency under load.

**The database was already fine**, and nothing was changed to "improve" it: the discovery feed is 0.03 ms (0.26 ms filtered by language, 0.03 ms for a
deep page) on the `(status, created_at, id)` and `(status, target_language, created_at, id)` indexes, and a cache-miss room lookup is 0.24 ms. The one
query that could grow into a problem is "does this host already have a live room?", run whenever a room is opened: 0.2 ms with a thousand live rooms but
9 ms with a hundred thousand, because it walked every live room and filtered by host. `V5` adds a small partial index on live rooms by host (0.025 ms at
any size). That is insurance for a bigger platform, not a win today.

**Where the time was:**

| Request | Redis round trips | SQL | Change |
|---|---|---|---|
| `GET /stage` | 2 -> 1 | 0 | the speakers and the queue are read together |
| `GET /participants` | 5 -> 2 | 0 | stage and presence go out together (`RosterRepository`), then one `MGET` of the leases of exactly those people |
| Raise a hand | 4 -> 2 | 0 | the stage snapshot that tells the room is one read |
| Take a seat | 5 -> 3 | 0 | same |
| LiveKit webhook (join / leave) | 3 -> 3 | 1 -> 0 | `findActiveRoom` used to query PostgreSQL every time; it now shares the room cache |
| Burst of webhooks when a room closes | N queries | 1 query | "no such room" is cached too |
| Presence batch (every 2 s) | 1 per changed room | | one pipelined read for all changed rooms |

Join (4 round trips) and leave (3) are left alone on purpose: each step depends on the one before it (ban check, then stage membership, then the host's
claim, then presence, then the room's numbers), so merging them would mean moving business rules into Lua for a small gain.

**LiveKit** is the other cost. Broadcasting a room event used to be a synchronous HTTP call to the media server on the request of the person who
caused it, even though a failed broadcast is only logged. It now runs on its own thread (`@Async`), so a stage change or a hand no longer waits for a round
trip to LiveKit; each event carries the state it announces and a timestamp, so clients keep the newest if two arrive out of order. Every call also has a
hard timeout (`livekit.request-timeout`, default 8 s) instead of OkHttp's 10 s each for connecting, writing and reading, so a slow media server fails a
request with a 502 instead of holding it open. `LiveKitCallsTest` proves both against a media server that takes 2.5 s to answer.

The image runs with `-XX:+UseCompactObjectHeaders`, which shrinks every object on a small instance.


## API

**Secure by default.** Every endpoint (except the LiveKit webhook) needs `Authorization: Bearer <Auth0 access token>`. Auth0 issues the token; this
service checks its RS256 signature against the tenant's JWKS, its issuer, its audience and its expiry (all Micronaut Security configuration), and names
the caller by the token's custom user-id claim (`https://sadafm.app/user_id`, a UUID set by an Auth0 post-login Action; anything else is a 401). The user
service documents the one-time Auth0 setup. Errors are RFC 9457 `application/problem+json` with a stable `type` such as `urn:SadaFM:live-communication:problem:stage-full`. LiveKit failures surface as 502 `media-server-error` with LiveKit's own error code in the detail.

**Access control.** Four rules, each enforced in one place and covered by a test:

1. *Signed in.* Every route is `@Secured(IS_AUTHENTICATED)`; only the signed LiveKit webhook and the `/health` probes answer without a token. A route
   with no rule is refused, not allowed.
2. *In the room.* Acting in a room (taking a seat, raising a hand, changing network mode, reacting, commenting, reading the chat) needs the caller to be in
   it: `RoomAccessValidator.requireInRoom`, which is `PresenceRepository.isPresent` (the comment script applies the same rule inside Redis, so a comment
   still costs one round trip). A person the host removed is never present, because joining refuses them and takes them out of the room, so they cannot
   get back through the stage either (taking a seat returns a LiveKit token with publish rights). 403 `not-in-room`.
3. *Host only.* Edit or close the room, remove, invite, move or mute a speaker, delete a comment, mute someone in the chat, pin a topic:
   `RoomAccessValidator.requireHost`, against the host in the database (the cache is evicted when the host changes).
4. *Yourself only.* Who the caller is comes from the verified token (`@CurrentUser`), never from a path or body, so nobody acts as someone else.

The framework's management endpoints (`/beans`, `/routes`, `/env`, `/loggers`, `/refresh`, `/threaddump`, `/flyway`, ...) are switched off
(`endpoints.all.enabled: false`): with only a login they reached their handlers for any signed-in user. Request bodies are capped at 64 KB
(`micronaut.server.max-request-size`), lists in a body and the language filter are bounded by Bean Validation, and what a person writes in the chat is
stripped of control characters and text-direction overrides and must contain something visible. Reading discovery data (the room list, a room, its
stage and who is in it) needs only a login: rooms are public, and anyone may join one as a listener.

| Method & path (under `/api/v1/voice-rooms`) | Who | Purpose |
|---|---|---|
| `POST /` | any | Create a room (`title`, `topic`, `targetLanguage`, `nativeLanguage`, `maxStageSeats`); the caller becomes host, is seated, and gets a session with a LiveKit token. A host who already has an active room gets that room back (re-join) instead of a second one |
| `GET /?targetLanguage=&size=&afterCreatedAt=&afterId=` | any | Active rooms, newest first, keyset-paginated: for the next page pass the last room's `createdAt` and `id`. Each room carries live `speakers`, `participantCount`, `handRaiseCount` (one batched Redis round trip) |
| `GET /feed` | any | The hallway's live view (server-sent events, `text/event-stream`): a `SNAPSHOT` with the open rooms first, then `ROOM_OPENED` / `ROOM_UPDATED` (with the room), `ROOM_CLOSED` (with the id) and `ROOM_STATS` (speakers, head count, raised hands, with the 2 s presence batch). One request is all a hallway needs: it applies the rest to that list, and a reconnect starts from a fresh `SNAPSHOT`. Events travel over Redis pub/sub (`voiceroom.feed`, Micronaut's `micronaut-redis-lettuce-pubsub`), so a hallway hears about rooms handled by any instance. A ping every 20 s keeps proxies from closing it |
| `GET /{roomId}` / `PATCH /{roomId}` / `DELETE /{roomId}` | any / host / host | Read (with live numbers) / update `title`, `topic`, `maxStageSeats` / close |
| `POST /{roomId}/participants/join` | any | Join: returns the room, a LiveKit token, the role and whether the user may publish |
| `POST .../participants/leave` | member | Leave |
| `GET .../participants` | any | Who is here: role + `ACTIVE`/`RECONNECTING` |
| `DELETE .../participants/{userId}` | host | Kick: frees their seat (promoting the next hand-raiser), disconnects them, revokes their LiveKit tokens and bars them from rejoining |
| `GET .../stage` | any | Speakers (host included) and hand-raise queue |
| `POST .../stage/join` / `POST .../stage/leave` | member | Take a free seat / step down (the host keeps theirs) |
| `POST .../stage/raise-hand` / `DELETE .../stage/raise-hand` | member | Raise (202) / lower hand |
| `POST .../reactions` `{"reaction": "HEART"}` | joined member | Show the room a reaction (`HEART`, `CLAP`, `THUMBS_UP`, `SMILE`, `SPARKLES`, `FIRE`, `PARTY`, `LAUGH`, `WOW`, `THANKS`): 202; 403 `not-in-room` unless joined; 429 `reacting-too-fast` within `voice-room.reaction-interval` (500ms) of your last one |
| `GET .../comments` | any | The room's chat as the caller opens it: `{comments, topic, muted}`, the last 50 comments oldest first, the pinned topic, and whether the host has muted the caller. Read once after the live link is up; after that `room-chat` events keep it current |
| `POST .../comments` `{"type": "TEXT", "content": "...", "correctedContent": "...", "replyTo": "<comment id>"}` | joined member | Comment (up to 500 characters) or, with `type: CORRECTION`, correct what someone said: `content` is what they said and `correctedContent` what it should be (required for a correction, refused on text). 201 with the comment, which also reaches everyone in the room as `COMMENT_POSTED`; 400 `invalid-comment` (empty once control characters and text-direction overrides are removed; any script and any emoji stay), 403 `not-in-room`, 403 `chat-muted`, 429 `commenting-too-fast` (`voice-room.comments-per-window` per `voice-room.comment-window`, 3 per 5 s by default, per person per room). The author is the caller; a comment carries their id, not their name or picture |
| `PUT .../comments/{commentId}/reaction` `{"reaction": "CLAP"}` / `DELETE .../comments/{commentId}/reaction` | joined member | React to a comment with one of the room reactions (`HEART`, `CLAP`, `THUMBS_UP`, `SMILE`, `SPARKLES`, `FIRE`, `PARTY`, `LAUGH`, `WOW`, `THANKS`), one per person per comment: a different one replaces theirs, `DELETE` takes it back. 204 (also when nothing changed, which tells the room nothing); 404 `comment-not-found`, 403 `not-in-room`, 403 `chat-muted`, 429 `reacting-too-fast` (the same in-memory throttle as room reactions). One script call decides it all. `GET .../comments` carries `reactions`: for each comment that has any, `{commentId, counts, mine}` |
| `DELETE .../comments/{commentId}` | host | Remove a comment for everyone (matched by its id, so a reply that names it stays): 204, also when it is already gone |
| `POST .../comments/mute/{userId}` / `DELETE .../comments/mute/{userId}` | host | Mute or unmute someone in the chat only: they stay in the room, on the stage and heard. 204; 422 `cannot-mute-host` |
| `PUT .../comments/topic` `{"text": "..."}` / `DELETE .../comments/topic` | host | Pin a topic (up to 200 characters) at the top of the chat, a question to answer or a word to use, or clear it. 204 |
| `POST .../stage/promote/{userId}` / `POST .../stage/demote/{userId}` | host | Put a user on the stage / step a speaker down |
| `POST .../stage/mute/{userId}` | host | Mute a speaker's microphone (they can unmute themselves) |
| `POST .../stage/network-mode` `{mode, secondaryTrackSidsToDrop, primaryTrackSidsToKeep}` | member | Prune / restore secondary tracks (low-bandwidth mode) |
| `POST /webhooks/livekit` | LiveKit | Signed webhook |

## Running

Needs JDK 25 and Docker. PostgreSQL and Redis are started automatically by Micronaut Test Resources for
`./gradlew run` and `./gradlew test`.

**Local development** - `./gradlew run` uses the default configuration (see Running locally above). Profiles are chosen with `MICRONAUT_ENVIRONMENTS`:
`cloud` (hosted Neon and Upstash, hardcoded in `application-cloud.yml`) and `quic` (HTTP/3).

```bash
./gradlew run                                      # local containers, security on
MICRONAUT_ENVIRONMENTS=quic ./gradlew run          # HTTP/3
```

Behind a TLS-inspecting corporate proxy (for example Zscaler) the JVM rejects LiveKit Cloud's re-signed certificate and
room creation fails with `media-server-unreachable` (`PKIX path building failed` in the log). Make the JVM trust the
OS keychain instead of editing `cacerts`: `export JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStoreType=KeychainStore -Djavax.net.ssl.trustStore=NONE"`.

**Deployed** - the default profile, security on:

```bash
export AUTH0_DOMAIN=<tenant>.auth0.com AUTH0_AUDIENCE=<API identifier>
export LIVEKIT_URL=wss://<your-livekit-host> LIVEKIT_API_KEY=<key> LIVEKIT_API_SECRET=<secret>
```

Configure LiveKit to send webhooks to `POST <your-host>/webhooks/livekit`.

Deployed environments also set `DATASOURCES_DEFAULT_URL/_USERNAME/_PASSWORD` and `REDIS_URI`.
Tunables with defaults: `voice-room.{presence-timeout,state-ttl,lease-ttl}`, `livekit.token-ttl`.

Redis must have keyspace notifications for expired keys (`notify-keyspace-events` containing `Ex`). The service tries
`CONFIG SET` at startup and logs a warning if that is forbidden (typical on managed Redis); set it there instead.

## Production runtime

- **Who does what.** HTTP/3 here only carries the *control plane* (room and stage calls, faster reconnects after a
  Wi-Fi to 4G switch). Voice packets travel over WebRTC (UDP, TURN-over-TLS as fallback) through LiveKit. Bad
  connections are handled by pruning subscriptions in LiveKit, not by server-side mixing (deliberately not built).
- **JVM:** `java -XX:+UseZGC -XX:+UseCompactObjectHeaders -XX:MaxRAMPercentage=75.0 -jar live-communication-service.jar`
  (generational ZGC is the default in Java 25; compact object headers are a product flag there).
- **Redis:** `notify-keyspace-events Ex` (see Running) so grace leases can expire into seat reclaims.
- **Ports:** the API gateway exposes `8080/TCP` and, with the `quic` profile, `8443/TCP+UDP`. LiveKit nodes need
  `7880/TCP`, `443/TCP` (TURN/TLS) and the configured UDP media range.
- **Databases:** PostgreSQL and Redis never share a transaction; services hold no database transaction while calling
  LiveKit or Redis.
- **Health:** `GET /health/liveness` and `/health/readiness` are anonymous (details hidden). Readiness goes 503 when
  Redis or PostgreSQL is unreachable and recovers by itself; with PostgreSQL down it answers in about 3 s
  (`datasources.default.connection-timeout`), while API calls fail with a 500 after the same 3 s.
- **Verified as a deployment** (built jar, external PostgreSQL and Redis, default profile, credentials only through
  environment variables): Flyway migrates, the service starts in about a second, unauthenticated calls
  answer 401, a real LiveKit room is created, joined, refused to a non-host and closed.

## Before going to production

Not built, or not verified, and worth deciding on:
- **Abandoned rooms stay listed.** LiveKit deletes an empty room after `emptyRoomTimeoutSeconds` (300 s), but nothing
  closes the PostgreSQL row, so a room whose host crashed stays `ACTIVE` in discovery until its host closes it. Handling
  LiveKit's `room_finished` webhook (or a janitor) would close that gap.
- **No rate limiting** is configured. CORS is configured by regex (`CORS_ALLOWED_ORIGINS`), and metrics/tracing/logs export is opt-in
  (see Runtime metrics).
- **One active room per host is not a database constraint**, so two simultaneous creates by one host can open two
  rooms (every lookup tolerates it).
- **The room feed is best effort.** Redis pub/sub does not keep messages: if Redis cannot be reached when a room opens or closes, the room
  still does and the hallways are not told; and a message sent while this instance's Redis connection is down and reconnecting is lost,
  so a hallway can be out of date until its stream reconnects (every connection starts from a fresh `SNAPSHOT`). Several instances share
  the feed, but that has been exercised only by publishing to the channel from a test, not with two running instances.
- **What a deleted account does to rooms (best effort).** The user service announces `USER_DELETED` on the Redis channel `user-events` (both
  services share that Redis); every instance then, in order: (1) for each open room the person hosts, **hands it to the person who has
  been on its stage the longest** (the room carries on; everyone is told through a `ROOM_UPDATED` that now carries the new `hostId`), or
  **closes it** when nobody else is on the stage (there is no moderator role yet: a stage speaker is the next best thing); (2) takes the
  person out of every room they are in (presence, raised hand, stage seat, then their media connection is cut and tokens revoked);
  (3) erases every room they ever hosted, closed ones included (titles and topics are their words), except rooms just handed over.
  Closing is one conditional `UPDATE`, so two instances (or a double click on End) cannot both close the same room. Pub/sub keeps no
  messages, so an announcement sent while an instance is disconnected is lost and the room stays as it was.
- **Several instances are untested.** Each instance listens for lease expiry and a webhook goes to one of them; the
  seat rule is idempotent but this has not been exercised with more than one instance.
- **No load test, no container image build and no HTTP/3 client test** have been run.
- **Rotate the Neon and Upstash credentials** committed in `application-cloud.yml` before the repository is shared (it is public).

## Deliberate decisions and known limits

- **The chat lives in Redis only.** The last 50 comments, their reactions, the topic and the mutes are kept there (with the room's 24 hour safety expiry) and are
  cleared when the room closes: there is no chat history to keep, so it costs PostgreSQL nothing. A person who joins late gets those 50, not more.
  The comment limit is a fixed window (the counter starts with a person's first comment and expires with the window), so a burst straddling two
  windows can briefly pass the limit.
- **There is no whispering.** The private two-person whisper rooms were removed on request (V4 drops `voice_rooms.allow_whisper`;
  V3, which added it, is kept because migrations are history).

- **Tokens are verified, not issued, here.** This service does not mint user JWTs; it trusts what Auth0 signs for its API, and a token without a UUID
  user-id claim is rejected with 401 (a Micronaut Security claims validator). A kicked user is barred from rejoining that room only.
- **Anyone can take a free seat.** Seats are first come, first served; the hand-raise queue only matters once the stage is
  full, and the host can always promote or demote.
- **Live stats are batched per room, not per request.** The discovery feed reads Postgres once and Redis as one
  pipelined batch. A single Lua call would be one command but breaks Redis Cluster, because each room's keys live in
  a different hash slot.
- **Low-bandwidth pruning is best-effort for auto-subscribing clients.** LiveKit documents no way to stop a client
  re-subscribing to new tracks on its own; for a reliable prune, connect clients with `autoSubscribe` disabled.
- **Webhooks are not guaranteed.** A lost `participant_left` means the lease is never started, so the seat is only
  freed when the user leaves or the host removes them. A lost `participant_left` also leaves that user listed as present until they leave or the room closes; a lost `participant_joined` only means a user who joined is dropped from the list after `voice-room.presence-timeout`.
- **HTTP/3 binds, but no HTTP/3 request was made.** The `quic` profile starts a QUIC (UDP) and a TCP+TLS listener on
  8443 and answers HTTPS; there was no HTTP/3 client available to test the QUIC path itself.
- **Lease expiry depends on Redis keyspace events**, which are not durable: if no instance is listening when a lease
  expires, the seat is not reclaimed until the user leaves or the host removes them.
- Room events are hints, not a log: they can be missed (best-effort delivery, clients that connect late), so clients should refetch `stage` / `participants` on connect and after a reconnect.
- Hand-raising does not verify the user has joined the room.
