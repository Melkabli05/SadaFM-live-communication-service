package com.sadafm.livecommunication.shared.observability;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import io.opentelemetry.sdk.trace.samplers.SamplingDecision;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;

import java.util.List;
import java.util.Set;

/**
 * Head sampler that always keeps traces for a small set of low-volume,
 * error-prone routes, and head-samples everything else at the configured ratio.
 *
 * <p>This is deliberately NOT "sample 100% of errors": a head sampler decides when
 * the root span starts, before the outcome exists, so it cannot know a request
 * will fail, and a span processor cannot resurrect a span the sampler dropped.
 * Keeping every error requires tail sampling in a collector (see
 * docs/observability notes in the repo README / staging notes). What this does
 * instead: the LiveKit webhook is low-volume and its failures (bad signature,
 * dropped participant events) are exactly the traces worth having, so its root
 * spans are always sampled; every other root keeps the previous
 * parentbased_traceidratio behaviour, and a valid parent's decision is always
 * respected so distributed traces stay whole.
 */
public class ErrorProneRouteSampler implements Sampler {

    /** Route fragments matched against the span name and route attributes at span start. */
    static final Set<String> ALWAYS_SAMPLED_ROUTES = Set.of("/webhooks/livekit");

    private static final List<AttributeKey<String>> ROUTE_ATTRIBUTES = List.of(
            AttributeKey.stringKey("http.route"),
            AttributeKey.stringKey("url.path"),
            AttributeKey.stringKey("http.target"));

    private final Sampler delegate;
    private final double ratio;

    public ErrorProneRouteSampler(double ratio) {
        this.ratio = Math.max(0.0, Math.min(1.0, ratio));
        this.delegate = Sampler.parentBased(Sampler.traceIdRatioBased(this.ratio));
    }

    @Override
    public SamplingResult shouldSample(Context parentContext, String traceId, String name,
                                       SpanKind spanKind,
                                       Attributes attributes, List<LinkData> parentLinks) {
        SpanContext parent = Span.fromContext(parentContext).getSpanContext();
        if (!parent.isValid() && isAlwaysSampled(name, attributes)) {
            return SamplingResult.create(SamplingDecision.RECORD_AND_SAMPLE);
        }
        return delegate.shouldSample(parentContext, traceId, name, spanKind, attributes, parentLinks);
    }

    private static boolean isAlwaysSampled(String name, Attributes attributes) {
        if (name != null && ALWAYS_SAMPLED_ROUTES.stream().anyMatch(name::contains)) {
            return true;
        }
        if (attributes == null) {
            return false;
        }
        return ROUTE_ATTRIBUTES.stream()
                .map(attributes::get)
                .anyMatch(value -> value != null
                        && ALWAYS_SAMPLED_ROUTES.stream().anyMatch(value::contains));
    }

    @Override
    public String getDescription() {
        return "ErrorProneRouteSampler{always=" + ALWAYS_SAMPLED_ROUTES
                + ", delegate=ParentBased{TraceIdRatioBased{" + ratio + "}}}";
    }
}
