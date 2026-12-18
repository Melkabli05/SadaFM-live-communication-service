package com.sadafm.livecommunication.room.integration;

import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

/** Synchronous persistence; unlike a notification dispatch, success means committed chat history. */
@Client(id = "user-service", errorType = JsonNode.class)
@Header(name = "X-Internal-Service-Secret", value = "${notifications.internal-secret:}")
public interface ChatInvitationClient {
    @Serdeable.Serializable
    record RoomInvitation(UUID roomId, String title, String targetLanguage) {}

    @Serdeable.Serializable
    record Dispatch(UUID senderId, UUID targetUserId, UUID conversationId,
                    UUID clientMessageId, RoomInvitation invitation) {}

    @Post("/api/v1/notifications/internal/chat-invitations")
    HttpResponse<Void> invite(@Body Dispatch request);
}

