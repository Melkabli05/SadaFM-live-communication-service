package com.sadafm.livecommunication.notification.integration;

import com.sadafm.livecommunication.notification.domain.NotificationDispatchPayload;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.client.annotation.Client;

/**
 * Micronaut declarative HTTP client for {@code user-service} internal notification dispatch.
 * Configured via {@code micronaut.http.services.user-service.url} and {@code notifications.internal-secret}.
 */
@Client(id = "user-service")
@Header(name = "X-Internal-Service-Secret", value = "${notifications.internal-secret:}")
public interface NotificationDispatchClient {

    @Post("/api/v1/notifications/internal/dispatch")
    void dispatch(@Body NotificationDispatchPayload payload);
}
