package com.sadafm.livecommunication.shared.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.inject.Singleton;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Bounded LiveKit webhook metrics, beside {@link BusinessMetrics} so tag cardinality
 * stays auditable in one package.
 *
 * <p>Every series is pre-registered from fixed tag value sets, so they exist at zero
 * before the first webhook and no caller can mint a series with a room id, user id,
 * or raw event name: unknown event types fold into {@code other} (egress_* and
 * ingress_* fold into {@code egress} / {@code ingress}), unknown outcomes are
 * dropped. Total series: 27 webhook events (9 types x 3 outcomes) + 4 webhook
 * failures + 2 gauges = 33.
 *
 * <p>The gauges are webhook-driven approximations, not a census: they move on
 * verified {@code participant_joined} / {@code participant_left} /
 * {@code room_started} / {@code room_finished} events for our rooms, floor at zero,
 * and drift if a webhook is lost, duplicated, or the service restarts mid-room.
 * Read them as "media-connected now, roughly", and trust presence in Redis for
 * anything user-facing. There is no audio-quality series: the client reports no
 * connection quality or bitrate to this service (checked 2026-12-13), so inventing
 * one would mean fabricating data; track_published / track_unpublished counts are
 * the media signal available server-side.
 */
@Singleton
public class LiveKitMetrics {

    private static final String[] EVENT_TYPES = {
            "room_started", "room_finished", "participant_joined", "participant_left",
            "track_published", "track_unpublished", "egress", "ingress", "other"};
    private static final String[] OUTCOMES = {"handled", "ignored", "failed"};

    private final Map<String, Counter> webhookEvents;
    private final Map<String, Counter> webhookFailures;
    private final AtomicLong activeParticipants = new AtomicLong();
    private final AtomicLong activeRooms = new AtomicLong();

    public LiveKitMetrics(MeterRegistry registry) {
        this.webhookEvents = Stream.of(EVENT_TYPES)
                .flatMap(type -> Stream.of(OUTCOMES)
                        .map(outcome -> Map.entry(type + ":" + outcome,
                                registry.counter("sadafm.livekit.webhook.events",
                                        "type", type, "outcome", outcome))))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        // Why a webhook never reached (or never finished) handling: signature and
        // parse failures have no trustworthy event type, so they live only here;
        // a handler failure is counted here and as outcome=failed above.
        this.webhookFailures = Stream.of("signature", "parse", "handler", "other")
                .collect(Collectors.toUnmodifiableMap(Function.identity(),
                        reason -> registry.counter("sadafm.livekit.webhook.failures", "reason", reason)));
        registry.gauge("sadafm.livekit.participants", activeParticipants);
        registry.gauge("sadafm.livekit.rooms", activeRooms);
    }

    /** One verified webhook; {@code type} folds to the fixed set, {@code outcome} must be in it. */
    public void webhookEvent(String type, String outcome) {
        Counter counter = webhookEvents.get(foldType(type) + ":" + outcome);
        if (counter != null) {
            counter.increment();
        }
    }

    /** One webhook failure; {@code reason} folds to {@code other} if unknown. */
    public void webhookFailure(String reason) {
        webhookFailures.getOrDefault(reason == null ? "other" : reason, webhookFailures.get("other")).increment();
    }

    public void participantJoined() {
        activeParticipants.incrementAndGet();
    }

    public void participantLeft() {
        activeParticipants.updateAndGet(value -> Math.max(0, value - 1));
    }

    public void roomStarted() {
        activeRooms.incrementAndGet();
    }

    public void roomFinished() {
        activeRooms.updateAndGet(value -> Math.max(0, value - 1));
    }

    private static String foldType(String type) {
        if (type == null) {
            return "other";
        }
        String normalized = type.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("egress")) {
            return "egress";
        }
        if (normalized.startsWith("ingress")) {
            return "ingress";
        }
        return Stream.of(EVENT_TYPES).anyMatch(normalized::equals) ? normalized : "other";
    }
}
