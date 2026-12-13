package com.sadafm.livecommunication.shared.observability;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.samplers.SamplingDecision;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ErrorProneRouteSamplerTest {

    private static final String TRACE_ID = "1234567890abcdef1234567890abcdef";

    // Ratio 0: anything sampled below is sampled by the route rule or the parent,
    // never by the delegate.
    private final ErrorProneRouteSampler sampler = new ErrorProneRouteSampler(0.0);

    @Test
    void webhookRootIsAlwaysSampled() {
        assertEquals(SamplingDecision.RECORD_AND_SAMPLE, decide(Context.root(), "POST /webhooks/livekit"));
        assertEquals(SamplingDecision.RECORD_AND_SAMPLE, decide(Context.root(), "POST",
                Attributes.of(io.opentelemetry.api.common.AttributeKey.stringKey("http.route"),
                        "/webhooks/livekit")));
    }

    @Test
    void otherRootsFollowTheRatio() {
        assertEquals(SamplingDecision.DROP, decide(Context.root(), "GET /rooms"));
    }

    @Test
    void parentDecisionIsRespectedEvenOnTheWebhookRoute() {
        assertEquals(SamplingDecision.DROP,
                decide(parentContext(false), "POST /webhooks/livekit"));
        assertEquals(SamplingDecision.RECORD_AND_SAMPLE,
                decide(parentContext(true), "GET /rooms"));
    }

    private SamplingDecision decide(Context parent, String name) {
        return decide(parent, name, Attributes.empty());
    }

    private SamplingDecision decide(Context parent, String name, Attributes attributes) {
        return sampler.shouldSample(parent, TRACE_ID, name, SpanKind.SERVER, attributes, List.of())
                .getDecision();
    }

    private static Context parentContext(boolean sampled) {
        SpanContext parent = SpanContext.create(TRACE_ID, "1234567890abcdef",
                sampled ? TraceFlags.getSampled() : TraceFlags.getDefault(), TraceState.getDefault());
        return Context.root().with(Span.wrap(parent));
    }
}
