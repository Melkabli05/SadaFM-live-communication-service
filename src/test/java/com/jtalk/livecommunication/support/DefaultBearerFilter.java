package com.sadafm.livecommunication.support;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.annotation.ClientFilter;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.runtime.server.EmbeddedServer;
import jakarta.inject.Inject;

/**
 * Lets tests issue plain GETs (room lookup, discovery) as an anonymous "viewer" without repeating a token: the filter attaches a
 * bound token plus a fresh DPoP proof for that request. The name is historical — it used to attach a plain Bearer token, which under
 * strict DPoP would silently break every GET test and mask missing-proof failures. The file and class keep their name so the change is
 * an edit, not a rename.
 *
 * <p>It still only fires on GETs: that is load-bearing, not a leftover. A POST/PUT/DELETE/PATCH sent without an Authorization header
 * must reach the server unauthenticated and answer 401, or the tests that assert "no token is rejected" would pass vacuously — the
 * filter would have authenticated them.
 */
@ClientFilter
class DefaultBearerFilter {

    @Inject
    EmbeddedServer embeddedServer;

    @RequestFilter
    void authenticateReads(MutableHttpRequest<?> request) {
        if (request.getMethod() == HttpMethod.GET && !request.getHeaders().contains(HttpHeaders.AUTHORIZATION)) {
            String baseUrl = embeddedServer.getURL().toString();
            baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            FakeAuth0.attachDpop(request, FakeAuth0.boundTokenFor(ApiTestBase.id("viewer")), baseUrl);
        }
    }
}
