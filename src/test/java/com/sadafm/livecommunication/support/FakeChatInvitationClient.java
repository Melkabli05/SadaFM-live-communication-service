package com.sadafm.livecommunication.support;

import com.sadafm.livecommunication.room.integration.ChatInvitationClient;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.json.tree.JsonNode;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

@Singleton
@Replaces(ChatInvitationClient.class)
public class FakeChatInvitationClient implements ChatInvitationClient {
    public final List<Dispatch> requests = new CopyOnWriteArrayList<>();
    public volatile HttpStatus status = HttpStatus.NO_CONTENT;
    public volatile String problemType;

    @Override
    public HttpResponse<Void> invite(Dispatch request) {
        requests.add(request);
        if (status.getCode() >= 400) {
            var response = HttpResponse.<JsonNode>status(status);
            var type = problemType;
            if (type != null) response.body(JsonNode.createObjectNode(Map.of("type", JsonNode.createStringNode(type))));
            throw new HttpClientResponseException("Test refusal", response);
        }
        return HttpResponse.status(status);
    }
}

