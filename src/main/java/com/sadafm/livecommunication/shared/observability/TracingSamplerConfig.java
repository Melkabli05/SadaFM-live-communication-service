package com.sadafm.livecommunication.shared.observability;

import io.micronaut.context.annotation.Factory;
import io.micronaut.tracing.opentelemetry.OpenTelemetryBuilderCustomizer;
import jakarta.inject.Singleton;

import java.util.Locale;
import java.util.Set;

/**
 * Installs {@link ErrorProneRouteSampler} through Micronaut's
 * {@link OpenTelemetryBuilderCustomizer} hook (the documented way to customize the
 * autoconfigured SDK before Micronaut creates the OpenTelemetry bean), via the
 * autoconfigure tracer-provider customizer.
 *
 * <p>The existing OTEL_TRACES_SAMPLER / OTEL_TRACES_SAMPLER_ARG settings keep their
 * meaning: always_on / always_off (and their parentbased forms) are left exactly
 * as configured, and the ratio arg feeds the sampler's delegate. Only the
 * ratio-based settings gain the always-sampled webhook route.
 */
@Factory
class TracingSamplerConfig {

    private static final Set<String> LEFT_AS_CONFIGURED = Set.of(
            "always_on", "always_off", "parentbased_always_on", "parentbased_always_off");

    @Singleton
    OpenTelemetryBuilderCustomizer errorProneRouteSampler() {
        return builder -> builder.addTracerProviderCustomizer((tracerProviderBuilder, config) -> {
            String sampler = config.getString("otel.traces.sampler");
            if (sampler != null && LEFT_AS_CONFIGURED.contains(sampler.toLowerCase(Locale.ROOT))) {
                return tracerProviderBuilder;
            }
            Double ratio = config.getDouble("otel.traces.sampler.arg");
            return tracerProviderBuilder.setSampler(
                    new ErrorProneRouteSampler(ratio == null ? 0.1 : ratio));
        });
    }
}
