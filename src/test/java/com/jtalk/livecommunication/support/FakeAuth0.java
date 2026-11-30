package com.sadafm.livecommunication.support;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.algorithms.Algorithm;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.MutableHttpRequest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.InvalidAlgorithmParameterException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

/**
 * A stand-in for the Auth0 tenant: an RSA key pair, a JWKS endpoint that publishes its public half, and access tokens shaped like Auth0's
 * (RS256, {@code kid}, issuer, audience, an {@code auth0|...} subject that is not a UUID, and the custom user-id claim an Auth0 Action adds).
 * The service validates them through its real configuration, so the tests exercise the same path as production, signature check included.
 * It also stands in for the DPoP side (RFC 9449): one EC P-256 key pair per test JVM, bound tokens that carry its thumbprint as
 * {@code cnf.jkt}, and proofs signed with it for a given method and URL.
 */
public final class FakeAuth0 {

    public static final String ISSUER = "https://SadaFM-test.eu.auth0.com/";
    public static final String AUDIENCE = "https://api.SadaFM.test";
    public static final String USER_ID_CLAIM = "https://sadafm.app/user_id";
    private static final String KEY_ID = "test-key";

    private static final KeyPair KEYS = newKeyPair();
    private static final String JWKS_URL = startJwksServer();

    /** One EC P-256 key pair for the whole test JVM: every DPoP proof is signed with it, and bound tokens carry its thumbprint. */
    private static final KeyPair DPOP_KEYS = newEcKeyPair();

    private FakeAuth0() {
    }

    /**
     * The properties that point the service at this fake tenant instead of the real one. The user-id claim name is deliberately not among
     * them: the service must read it from its own application.yml, as in production (an override here once hid a placeholder that resolved
     * to {@code //SadaFM.app/user_id}, so every real token was rejected).
     */
    public static Map<String, String> properties() {
        return Map.of(
                "micronaut.security.token.jwt.signatures.jwks.auth0.url", JWKS_URL,
                "micronaut.security.token.jwt.claims-validators.issuer", ISSUER,
                "micronaut.security.token.jwt.claims-validators.audience", AUDIENCE);
    }

    /** A valid access token for this user. */
    public static String tokenFor(UUID userId) {
        return sign(baseToken("auth0|" + userId).withClaim(USER_ID_CLAIM, userId.toString()), KEYS);
    }

    /** Everything a good token has except the user-id claim, so a test can leave out or change one thing. */
    public static JWTCreator.Builder baseToken(String subject) {
        return JWT.create()
                .withKeyId(KEY_ID)
                .withIssuer(ISSUER)
                // Auth0 lists the API and, when the app asked for the openid scope, its own userinfo endpoint too: two audiences, not one.
                .withAudience(AUDIENCE, ISSUER + "userinfo")
                .withSubject(subject)
                .withExpiresAt(new Date(System.currentTimeMillis() + 3_600_000));
    }

    public static String sign(JWTCreator.Builder token) {
        return sign(token, KEYS);
    }

    /** Signs with a key the service has never been told about, as a forger would. */
    public static String signWithAnotherKey(JWTCreator.Builder token) {
        return sign(token, newKeyPair());
    }

    private static String sign(JWTCreator.Builder token, KeyPair keys) {
        return token.sign(Algorithm.RSA256((RSAPublicKey) keys.getPublic(), (RSAPrivateKey) keys.getPrivate()));
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- DPoP (RFC 9449) -----------------------------------------------------------------------------------

    /** The shared DPoP key pair, for tests that need to mint a proof with custom claims (stale iat, wrong typ). */
    public static KeyPair dpopKeyPair() {
        return DPOP_KEYS;
    }

    /** A fresh EC P-256 key pair, for the "wrong key" proof (its thumbprint does not match the bound token's cnf). */
    public static KeyPair newEcKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The public JWK of a DPoP key pair (no private material), as it appears in a proof's header. */
    public static ECKey publicJwk(KeyPair dpopKeys) {
        return new ECKey.Builder(ECKey.Curve.P_256, (ECPublicKey) dpopKeys.getPublic()).build();
    }

    /** The RFC 7638 SHA-256 thumbprint of a DPoP key pair's public JWK — the value a bound token carries as cnf.jkt. */
    public static String jwkThumbprint(KeyPair dpopKeys) {
        try {
            return publicJwk(dpopKeys).computeThumbprint().toString();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A valid access token for this user, bound to the shared DPoP key (cnf.jkt = its thumbprint). */
    public static String boundTokenFor(UUID userId) {
        return signWithCnf(baseToken("auth0|" + userId).withClaim(USER_ID_CLAIM, userId.toString()), DPOP_KEYS);
    }

    /** Signs any token builder with cnf.jkt for the given DPoP key, so a custom-shaped token can still be bound. */
    public static String signWithCnf(JWTCreator.Builder token, KeyPair dpopKeys) {
        return sign(token.withClaim("cnf", Map.of("jkt", jwkThumbprint(dpopKeys))), KEYS);
    }

    /** A DPoP proof for this method and URL, signed with the shared key and bound to this access token (fresh iat/jti). */
    public static String dpopProofFor(String method, String url, String accessToken) {
        return dpopProofFor(method, url, accessToken, DPOP_KEYS, Instant.now().getEpochSecond(), "dpop+jwt");
    }

    /** The same, signed with an explicit key pair (a fresh one makes the proof fail the binding check). */
    public static String dpopProofFor(String method, String url, String accessToken, KeyPair dpopKeys) {
        return dpopProofFor(method, url, accessToken, dpopKeys, Instant.now().getEpochSecond(), "dpop+jwt");
    }

    /** Full control for negative tests: a custom iat (epoch seconds) and typ. */
    public static String dpopProofFor(String method, String url, String accessToken, KeyPair dpopKeys, long iatEpochSeconds, String typ) {
        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                    .type(new JOSEObjectType(typ))
                    .jwk(publicJwk(dpopKeys))
                    .build();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .jwtID(UUID.randomUUID().toString())
                    .claim("htm", method)
                    .claim("htu", url)
                    .claim("ath", ath(accessToken))
                    .issueTime(Date.from(Instant.ofEpochSecond(iatEpochSeconds)))
                    .build();
            SignedJWT proof = new SignedJWT(header, claims);
            proof.sign(new ECDSASigner((ECPrivateKey) dpopKeys.getPrivate()));
            return proof.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A proof with alg none (unsigned): the validator must reject it before looking at the key or the claims. */
    public static String dpopProofUnsigned(String method, String url, String accessToken) {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.NONE)
                .type(new JOSEObjectType("dpop+jwt"))
                .jwk(publicJwk(DPOP_KEYS))
                .build();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .jwtID(UUID.randomUUID().toString())
                .claim("htm", method)
                .claim("htu", url)
                .claim("ath", ath(accessToken))
                .issueTime(new Date())
                .build();
        return new PlainJWT(header, claims).serialize();
    }

    /** Attaches DPoP auth to a test request: Authorization: DPoP &lt;token&gt; plus a fresh proof for its method and URL. */
    public static <T> MutableHttpRequest<T> attachDpop(MutableHttpRequest<T> request, String accessToken, String baseUrl) {
        String url = absoluteUrl(request, baseUrl);
        return request.header(HttpHeaders.AUTHORIZATION, "DPoP " + accessToken)
                .header("DPoP", dpopProofFor(request.getMethod().name(), url, accessToken));
    }

    /** The absolute URL a proof is made for: the request's own URL when absolute, else the server's base plus its path (no query). */
    public static String absoluteUrl(MutableHttpRequest<?> request, String baseUrl) {
        URI uri = request.getUri();
        if (uri.isAbsolute()) {
            return stripQueryAndFragment(uri.toString());
        }
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return base + request.getPath();
    }

    private static String stripQueryAndFragment(String url) {
        int cut = url.length();
        int query = url.indexOf('?');
        if (query != -1) {
            cut = Math.min(cut, query);
        }
        int fragment = url.indexOf('#');
        if (fragment != -1) {
            cut = Math.min(cut, fragment);
        }
        return url.substring(0, cut);
    }

    /** ath: base64url(SHA-256(access token)). */
    private static String ath(String accessToken) {
        try {
            return Base64URL.encode(MessageDigest.getInstance("SHA-256")
                    .digest(accessToken.getBytes(StandardCharsets.UTF_8))).toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String startJwksServer() {
        RSAPublicKey key = (RSAPublicKey) KEYS.getPublic();
        String jwks = """
                {"keys":[{"kty":"RSA","use":"sig","alg":"RS256","kid":"%s","n":"%s","e":"%s"}]}
                """
                .formatted(KEY_ID, base64Url(key.getModulus()), base64Url(key.getPublicExponent()));
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/.well-known/jwks.json", exchange -> {
                byte[] body = jwks.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();   // its threads are daemons: it ends with the test JVM
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/.well-known/jwks.json";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String base64Url(BigInteger number) {
        byte[] bytes = number.toByteArray();
        int start = bytes[0] == 0 ? 1 : 0;   // a positive number's leading sign byte is not part of the key
        return Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.Arrays.copyOfRange(bytes, start, bytes.length));
    }
}
