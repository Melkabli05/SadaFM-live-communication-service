package com.sadafm.livecommunication.config;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.Ed25519Verifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.SignedJWT;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.server.util.HttpHostResolver;
import io.micronaut.security.token.Claims;
import io.micronaut.security.token.jwt.validator.GenericJwtClaimsValidator;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Enforces DPoP (RFC 9449) on every authenticated request: the access token alone is no longer enough, the caller
 * must also prove possession of the key the token is bound to, with a fresh proof made for this exact request.
 *
 * <p>Micronaut Security has no native DPoP support, so this is a {@link GenericJwtClaimsValidator} (sibling of
 * {@link UserIdClaimValidator}): it runs inside the JWT validator, after the access token's RS256 signature,
 * issuer, audience and expiry have passed and before any controller runs. Returning {@code false} rejects the
 * token with 401. Anonymous routes never reach it. It deliberately does not re-check the access token's
 * signature, issuer, audience or expiry — the built-in validator already did that.
 *
 * <p>Every check below fails closed: any failure, any malformed value, any Redis error rejects the request.
 * Rejections are logged at DEBUG without the token or the proof — both are bearer credentials while valid.
 * The checks run cheapest-first, and the replay claim runs last, so only a fully valid proof consumes its
 * {@code jti}.
 */
@Singleton
@RequiredArgsConstructor
class DpopProofValidator implements GenericJwtClaimsValidator<HttpRequest<?>> {

    private static final Logger LOG = LoggerFactory.getLogger(DpopProofValidator.class);

    /** Replay claims live in the Redis both services share, under their own namespace. */
    private static final String REPLAY_KEY_PREFIX = "live:dpop:jti:";
    /** How long the replay claim may block: a hung Redis fails this request closed instead of hanging the caller. */
    private static final long REDIS_TIMEOUT_SECONDS = 2;
    /** A public key never carries these JWK members; a proof that smuggles one is rejected. */
    private static final Set<String> PRIVATE_JWK_MEMBERS = Set.of("d", "p", "q", "dp", "dq", "qi", "k");
    /** Only asymmetric key types may sign a proof (a symmetric "oct" key is not proof of possession). */
    private static final Set<String> ASYMMETRIC_KEY_TYPES = Set.of("EC", "RSA", "OKP");
    /** A bound on the replay key, so a hostile proof cannot make Redis store an absurd value. */
    private static final int MAX_JTI_LENGTH = 256;

    private final StatefulRedisConnection<String, String> redis;
    private final DpopProperties properties;
    private final HttpHostResolver hostResolver;

    @Override
    public boolean validate(Claims claims, HttpRequest<?> request) {
        if (request == null) {
            return false;
        }
        try {
            return validateProof(claims, request);
        } catch (Exception e) {
            LOG.debug("DPoP proof rejected: {}", e.toString());
            return false;
        }
    }

    private boolean validateProof(Claims claims, HttpRequest<?> request) throws Exception {
        // 1. The access token must arrive as DPoP, never Bearer. A DPoP-bound token sent as Bearer is rejected
        // (RFC 9449 section 7.2); a missing Authorization header is rejected too.
        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION).orElse(null);
        if (authorization == null || !authorization.regionMatches(true, 0, "DPoP ", 0, 5)) {
            return false;
        }
        String accessToken = authorization.substring(5).trim();
        if (accessToken.isEmpty() || accessToken.indexOf(' ') != -1 || accessToken.indexOf('\t') != -1) {
            return false;
        }

        // 2. At most one DPoP header, and its value parses as a single JWT (three parts).
        var dpopHeaders = request.getHeaders().getAll("DPoP");
        if (dpopHeaders.size() != 1) {
            return false;
        }
        String proof = dpopHeaders.get(0);
        if (proof.split("\\.", -1).length != 3) {
            return false;
        }
        SignedJWT proofJwt;
        try {
            proofJwt = SignedJWT.parse(proof);
        } catch (ParseException e) {
            return false;
        }

        JWSHeader header = proofJwt.getHeader();
        // 4. typ must be dpop+jwt.
        if (header.getType() == null || !"dpop+jwt".equals(header.getType().getType())) {
            return false;
        }
        // 5. alg is a registered asymmetric algorithm, never none. Only ES256 is accepted: that is all the
        // Auth0 SPA SDK generates.
        JWSAlgorithm alg = header.getAlgorithm();
        if (alg == null || JWSAlgorithm.NONE.equals(alg) || !properties.allowedAlgs().contains(alg.getName())) {
            return false;
        }
        // 6/7. The proof carries its own public key in the header's jwk. It must be public-only and asymmetric.
        JWK jwk = header.getJWK();
        if (jwk == null || !ASYMMETRIC_KEY_TYPES.contains(jwk.getKeyType().getValue()) || hasPrivateMaterial(jwk)) {
            return false;
        }
        // 6. The signature verifies with that key. The proof is self-signed: trust comes from step 10
        // (the binding to the access token), not from this key.
        if (!proofJwt.verify(verifierFor(jwk))) {
            return false;
        }

        // 3. Required claims present.
        var proofClaims = proofJwt.getJWTClaimsSet();
        String jti = proofClaims.getJWTID();
        String htm = proofClaims.getStringClaim("htm");
        String htu = proofClaims.getStringClaim("htu");
        String ath = proofClaims.getStringClaim("ath");
        Date iat = proofClaims.getIssueTime();
        if (jti == null || jti.isBlank() || jti.length() > MAX_JTI_LENGTH
                || htm == null || htu == null || ath == null || iat == null) {
            return false;
        }
        // 8. htm is the request method, exactly.
        if (!htm.equals(request.getMethod().name())) {
            return false;
        }
        // 9. htu is the request URI, ignoring query and fragment, after normalization (see expectedRequestUri).
        String expectedHtu = normalizeHtu(expectedRequestUri(request));
        String proofHtu = normalizeHtu(htu);
        if (expectedHtu == null || proofHtu == null || !proofHtu.equals(expectedHtu)) {
            return false;
        }

        // 10. Binding, the core check: cnf.jkt in the access token must equal the RFC 7638 SHA-256 thumbprint
        // of the proof's key. An access token with no cnf.jkt at all is rejected.
        Object cnf = claims.get("cnf");
        if (!(cnf instanceof Map<?, ?> cnfMap)) {
            return false;
        }
        Object jkt = cnfMap.get("jkt");
        if (!(jkt instanceof String jktString)) {
            return false;
        }
        String thumbprint = jwk.computeThumbprint().toString();
        if (!MessageDigest.isEqual(jktString.getBytes(StandardCharsets.UTF_8),
                thumbprint.getBytes(StandardCharsets.UTF_8))) {
            return false;
        }

        // 11. ath binds the proof to this access token: base64url(SHA-256(access token)).
        String expectedAth = base64UrlSha256(accessToken);
        if (!MessageDigest.isEqual(ath.getBytes(StandardCharsets.UTF_8),
                expectedAth.getBytes(StandardCharsets.UTF_8))) {
            return false;
        }

        // 12. Freshness. 60 s old / 30 s in the future is a deliberate middle ground, not a standard value:
        // RFC 9449 leaves the window to the server. 60 s is far longer than any honest request takes (the Auth0
        // SDK mints a fresh proof per request) and far shorter than a useful replay window, while 30 s of future
        // leeway absorbs clock skew between the caller's device and this server without admitting stale proofs.
        long iatSeconds = iat.getTime() / 1000;
        long nowSeconds = Instant.now().getEpochSecond();
        if (iatSeconds > nowSeconds + properties.futureLeeway().getSeconds()
                || nowSeconds - iatSeconds > properties.maxProofAge().getSeconds()) {
            return false;
        }

        // 13. Replay protection: claim the jti atomically, SET key 1 NX EX <ttl>. The first claim wins and a
        // replay loses; a proof older than the TTL is already rejected by step 12, so the key cannot outlive it.
        return claimJti(jti);
    }

    /**
     * The URI the proof must name. The browser signs the PUBLIC URL (https://sadafm.com/api/...), but this
     * service sits behind Vercel rewrites and Render, so the request arrives at the Render origin. Micronaut's
     * {@link HttpHostResolver} rebuilds the public host from the forwarded headers when they are present —
     * the {@code Forwarded} header, then {@code X-Forwarded-Host} / {@code X-Forwarded-Proto} (the other
     * {@code X-Forwarded-} headers are only consulted when {@code X-Forwarded-Host} is present), then the
     * {@code Host} header, then the request URI itself — so in production the expected URI is the public one,
     * and locally or in tests, where no proxy headers exist, it is simply the URI the request arrived at.
     * Assumption: Vercel and Render are trusted to set these headers and pass the original host through.
     * Verify on deploy: a proof signed for the public URL must pass when the request comes through Vercel
     * (SecurityApiTest covers the header handling itself, with a fake public host).
     * Residual risk, judged acceptable: a client that reaches the Render origin directly can send its own
     * {@code X-Forwarded-Host}. That only lets a stolen (token, proof) pair be replayed against the host it
     * was made for — the proof is still bound to the token (steps 10–11) and to the path and method
     * (steps 8–9) — so it creates no new replay target.
     */
    private String expectedRequestUri(HttpRequest<?> request) {
        String base = hostResolver.resolve(request);
        if (base == null) {
            return null;
        }
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String rawPath = request.getUri().getRawPath();
        String path = (rawPath == null || rawPath.isEmpty()) ? request.getPath() : rawPath;
        return base + path;
    }

    /** Normalizes a URI for comparison: lowercase scheme and host, default ports stripped, no query or fragment. */
    private static String normalizeHtu(String raw) {
        if (raw == null) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            return null;
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            return null;
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return null;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if ((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443)) {
            port = -1;
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        return scheme + "://" + host + (port == -1 ? "" : ":" + port) + path;
    }

    private static boolean hasPrivateMaterial(JWK jwk) {
        return jwk.toJSONObject().keySet().stream().anyMatch(PRIVATE_JWK_MEMBERS::contains);
    }

    private static JWSVerifier verifierFor(JWK jwk) throws JOSEException {
        if (jwk instanceof ECKey ecKey) {
            return new ECDSAVerifier(ecKey);
        }
        if (jwk instanceof RSAKey rsaKey) {
            return new RSASSAVerifier(rsaKey);
        }
        if (jwk instanceof OctetKeyPair octetKeyPair) {
            return new Ed25519Verifier(octetKeyPair);
        }
        throw new JOSEException("Unsupported DPoP key type: " + jwk.getKeyType());
    }

    private boolean claimJti(String jti) {
        String key = REPLAY_KEY_PREFIX + jti;
        try {
            String claimed = redis.async()
                    .set(key, "1", SetArgs.Builder.nx().ex(properties.replayTtl().getSeconds()))
                    .get(REDIS_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return "OK".equals(claimed);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException e) {
            LOG.debug("DPoP replay check failed: {}", e.toString());
            return false;
        }
    }

    private static String base64UrlSha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64URL.encode(digest).toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
