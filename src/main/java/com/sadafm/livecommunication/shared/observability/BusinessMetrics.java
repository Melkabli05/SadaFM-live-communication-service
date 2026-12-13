package com.sadafm.livecommunication.shared.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.inject.Singleton;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The bounded business counters, in one place so tag cardinality is auditable.
 *
 * <p>Every counter is pre-registered with a fixed tag value set, so the series exist
 * (at zero) before the first event and no caller can mint a new series with a user
 * id, room id, language, or any other unbounded value: unknown values fold into the
 * existing {@code other} series where one exists, and are dropped where it does not.
 * Total series: 1 rooms-created + 3 join positions + 2 quiz scopes
 * + 12 notification dispatches (4 types x 3 outcomes) + 14 DPoP rejection
 * reasons = 32.
 *
 * <p>Names follow the {@code sadafm.*} convention used by user-service; the OTLP
 * registry exports them to Grafana Cloud alongside the JVM/HTTP meters, where dots
 * become underscores and counters gain a {@code _total} suffix
 * (e.g. {@code sadafm_rooms_created_total}).
 */
@Singleton
public class BusinessMetrics {

    private final Counter roomsCreated;
    private final Map<String, Counter> roomJoins;
    private final Map<String, Counter> quizCompleted;
    private final Map<String, Counter> notificationsDispatched;
    private final Map<String, Counter> dpopRejections;

    public BusinessMetrics(MeterRegistry registry) {
        this.roomsCreated = registry.counter("sadafm.rooms.created");
        this.roomJoins = counters(registry, "sadafm.room.joins", "position",
                "on_stage", "queued", "audience");
        // A quiz question completes when its answer is revealed by the timer; the
        // chain completes when the review phase clears the activity. See
        // EngagementTimerService.
        this.quizCompleted = counters(registry, "sadafm.quiz.completed", "scope",
                "question", "chain");
        // NotificationType values, duplicated as strings: shared code may not depend
        // on the notification feature (ArchitectureTest), and the fixed list is the
        // cardinality guard. A new NotificationType must be added here to be counted.
        // This service dispatches to user-service, which owns persistence and FCM;
        // outcome is the dispatch result, not a delivery result.
        this.notificationsDispatched = Stream.of(
                        "host_went_live", "room_direct_invite", "comment_mention", "comment_reply")
                .flatMap(type -> Stream.of("sent", "failed", "skipped")
                        .map(outcome -> Map.entry(type + ":" + outcome,
                                registry.counter("sadafm.notifications.dispatched",
                                        "type", type, "outcome", outcome))))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        // One value per rejection branch in DpopProofValidator, plus other.
        this.dpopRejections = counters(registry, "sadafm.dpop.rejections", "reason",
                "scheme", "header_count", "typ", "alg", "jwk", "signature", "claims",
                "htm", "htu", "iat", "ath", "cnf", "jti", "other");
    }

    private static Map<String, Counter> counters(MeterRegistry registry, String name, String tag, String... values) {
        return Stream.of(values).collect(Collectors.toUnmodifiableMap(
                Function.identity(),
                value -> registry.counter(name, tag, value)));
    }

    /** A new room row was opened (re-joining an existing active room does not count). */
    public void roomCreated() {
        roomsCreated.increment();
    }

    /** A join succeeded; {@code position} is on_stage, queued, or audience. */
    public void roomJoined(String position) {
        Counter counter = roomJoins.get(position);
        if (counter != null) {
            counter.increment();
        }
    }

    /** A quiz {@code scope} completed: one question, or the whole chain. */
    public void quizCompleted(String scope) {
        Counter counter = quizCompleted.get(scope);
        if (counter != null) {
            counter.increment();
        }
    }

    /** One notification dispatch to user-service; {@code type} is a NotificationType name. */
    public void notificationDispatched(String type, String outcome) {
        if (type == null || outcome == null) {
            return;
        }
        Counter counter = notificationsDispatched.get(type.toLowerCase(Locale.ROOT) + ":" + outcome);
        if (counter != null) {
            counter.increment();
        }
    }

    /** One DPoP proof rejection; {@code reason} folds to {@code other} if unknown. */
    public void dpopRejection(String reason) {
        dpopRejections.getOrDefault(reason, dpopRejections.get("other")).increment();
    }
}
