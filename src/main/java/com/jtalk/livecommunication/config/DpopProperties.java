package com.sadafm.livecommunication.config;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;

import java.time.Duration;
import java.util.List;

/**
 * Tunables for DPoP proof verification (RFC 9449), bound from the {@code dpop.*} properties.
 *
 * @param maxProofAge how old a proof may be: a proof older than this is rejected, so a stolen proof is useless
 *                    almost at once (60 s; the Auth0 SDK mints a fresh proof per request).
 * @param futureLeeway how far in the future a proof's {@code iat} may be, to absorb clock skew between the
 *                     caller's device and this server (30 s).
 * @param replayTtl how long a proof's {@code jti} stays claimed in Redis: 300 s, five times the oldest proof
 *                  the age check admits, so a replay window cannot outlive the proof itself.
 * @param allowedAlgs the JWS algorithms a proof may use: ES256 only, because that is all the Auth0 SPA SDK
 *                    generates (and the only asymmetric algorithm DPoP needs here).
 */
@ConfigurationProperties("dpop")
public record DpopProperties(
        @Bindable(defaultValue = "PT60S") Duration maxProofAge,
        @Bindable(defaultValue = "PT30S") Duration futureLeeway,
        @Bindable(defaultValue = "PT300S") Duration replayTtl,
        @Bindable(defaultValue = "ES256") List<String> allowedAlgs) {
}
