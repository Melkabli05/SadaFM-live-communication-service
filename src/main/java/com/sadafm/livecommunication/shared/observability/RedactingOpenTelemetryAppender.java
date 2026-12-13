package com.sadafm.livecommunication.shared.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * The OpenTelemetry Logback appender, with a redaction pass before anything leaves
 * the process. Console logging keeps the full record; the OTLP copy does not.
 *
 * <p>Why: log lines in this service carry room and user UUIDs and DPoP htu URLs, and
 * exception messages can carry SQL detail or Redis keys. Chat content, room
 * titles, and display names are never logged, and stay out of the export. None of that belongs in Grafana Cloud. So the exported record
 * keeps level, logger, timestamp, and the redacted message; the throwable is
 * reduced to its class name (no message, no stack trace), MDC is not forwarded
 * (trace/span correlation comes from the OpenTelemetry context the appender
 * itself reads, not from MDC), and identifiers in the message are masked.
 *
 * <p>Configured in logback.xml; Micronaut installs its OpenTelemetry bean into
 * appender instances of this type automatically, and export only happens when
 * {@code OTEL_LOGS_EXPORTER=otlp}. Attached directly to the root logger, never
 * behind an async appender, so the logging thread's trace context is still live.
 */
public class RedactingOpenTelemetryAppender extends OpenTelemetryAppender {

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");
    /** Auth0-style subjects: {@code auth0|...}, {@code google-oauth2|...}. */
    private static final Pattern SUBJECT_PATTERN = Pattern.compile("\\b[A-Za-z0-9_-]+\\|[A-Za-z0-9._-]+");
    /** Quoted literals, e.g. values embedded in a SQL or constraint message. */
    private static final Pattern QUOTED_PATTERN = Pattern.compile("'[^']*'");
    /** Long opaque tokens (device tokens, hashes, keys) that survived the above. */
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\\b[A-Za-z0-9_:\\-]{40,}\\b");

    @Override
    public void append(ILoggingEvent event) {
        if (event == null) {
            return;
        }
        LoggingEvent copy = new LoggingEvent();
        copy.setLoggerName(event.getLoggerName());
        copy.setLevel(event.getLevel() != null ? event.getLevel() : Level.INFO);
        copy.setThreadName(event.getThreadName());
        copy.setTimeStamp(event.getTimeStamp());
        String message = redact(event.getFormattedMessage());
        if (event.getThrowableProxy() != null) {
            message = message + " [exception: " + simpleName(event.getThrowableProxy().getClassName()) + "]";
        }
        copy.setMessage(message);
        copy.setArgumentArray(new Object[0]);
        copy.setMDCPropertyMap(Map.of());
        super.append(copy);
    }

    static String redact(String message) {
        if (message == null) {
            return "";
        }
        String redacted = URL_PATTERN.matcher(message).replaceAll("[url]");
        redacted = UUID_PATTERN.matcher(redacted).replaceAll("[uuid]");
        redacted = EMAIL_PATTERN.matcher(redacted).replaceAll("[email]");
        redacted = SUBJECT_PATTERN.matcher(redacted).replaceAll("[subject]");
        redacted = QUOTED_PATTERN.matcher(redacted).replaceAll("'?'");
        redacted = TOKEN_PATTERN.matcher(redacted).replaceAll("[redacted]");
        return redacted;
    }

    private static String simpleName(String className) {
        if (className == null) {
            return "unknown";
        }
        int dot = className.lastIndexOf('.');
        return dot >= 0 ? className.substring(dot + 1) : className;
    }
}
