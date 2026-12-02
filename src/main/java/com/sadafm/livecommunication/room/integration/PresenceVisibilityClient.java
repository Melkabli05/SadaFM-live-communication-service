package com.sadafm.livecommunication.room.integration;

import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.client.annotation.Client;

import java.util.List;
import java.util.UUID;

@Client(id = "user-presence")
@Header(name = "X-Internal-Service-Secret", value = "${notifications.internal-secret:}")
public interface PresenceVisibilityClient {
    @Post("/api/v1/notifications/internal/presence-visibility")
    List<UUID> visibleUsers(@Body List<UUID> userIds);
}
