package com.sadafm.livecommunication.config;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.security.token.reader.TokenReader;
import jakarta.inject.Singleton;

import java.util.Optional;

/**
 * Reads the access token from an {@code Authorization: DPoP <token>} header. The built-in BearerTokenReader only
 * accepts the {@code Bearer} prefix, so without this reader a DPoP token would never reach the JWT validator at
 * all. It is deliberately scheme-disjoint from the Bearer reader — each returns empty for the other's scheme —
 * so their relative order does not matter.
 */
@Singleton
class DpopTokenReader implements TokenReader<HttpRequest<?>> {

    private static final String SCHEME_PREFIX = "DPoP ";

    @Override
    public Optional<String> findToken(HttpRequest<?> request) {
        return request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)
                .filter(value -> value.regionMatches(true, 0, SCHEME_PREFIX, 0, SCHEME_PREFIX.length()))
                .map(value -> value.substring(SCHEME_PREFIX.length()).trim())
                .filter(token -> !token.isEmpty() && token.indexOf(' ') == -1 && token.indexOf('\t') == -1);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
