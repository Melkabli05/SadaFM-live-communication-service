package com.sadafm.livecommunication.room.web;

import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.room.dto.request.BatchPresenceRequest;
import com.sadafm.livecommunication.room.dto.request.CreateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.request.ChatRoomInviteRequest;
import com.sadafm.livecommunication.room.dto.request.InviteToRoomRequest;
import com.sadafm.livecommunication.room.dto.request.TransferHostRequest;
import com.sadafm.livecommunication.room.dto.request.UpdateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.response.UserLivePresenceResponse;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.service.RoomPresenceService;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.client.exceptions.HttpClientException;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Patch;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.validation.Validated;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import static com.sadafm.livecommunication.shared.config.CommunicationConstants.MAX_PAGE_SIZE;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Controller("/api/v1/voice-rooms")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.VIRTUAL)
@Validated
@RequiredArgsConstructor
class VoiceRoomController {

    private final VoiceRoomService rooms;
    private final RoomPresenceService roomPresence;

    @Post
    HttpResponse<RoomSessionResponse> createRoom(@CurrentUser UUID userId, @Body @Valid CreateVoiceRoomRequest request) {
        RoomSessionResponse session = rooms.createRoom(userId, request);
        return HttpResponse.created(session, URI.create("/api/v1/voice-rooms/" + session.room().id()));
    }

    /**
     * Keyset pagination: the first page needs no cursor; for the next one pass the last room's {@code createdAt} and
     * {@code id} as {@code afterCreatedAt} and {@code afterId}. Micronaut binds the values, no cursor token needed.
     */
    @Get
    CursoredPage<VoiceRoomResponse> listActiveRooms(@CurrentUser UUID userId,
                                                    @Nullable @QueryValue @Size(max = 10) String targetLanguage,
                                                    @QueryValue(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size,
                                                    @Nullable @QueryValue Instant afterCreatedAt,
                                                    @Nullable @QueryValue UUID afterId,
                                                    @Nullable @QueryValue String expand) {
        CursoredPage<VoiceRoomResponse> page = rooms.listActiveRooms(targetLanguage, size, afterCreatedAt, afterId, "speakers".equalsIgnoreCase(expand));
        // The list itself is shared and cached; bans are per-user, so they are filtered here, after the cache.
        Set<UUID> banned = roomPresence.bannedRoomIds(userId, page.getContent().stream().map(VoiceRoomResponse::id).toList());
        if (banned.isEmpty()) {
            return page;
        }
        List<VoiceRoomResponse> visible = page.getContent().stream()
                .filter(room -> !banned.contains(room.id()))
                .toList();
        return CursoredPage.of(visible, page.getPageable(), page.getCursors(), null);
    }

    @Get("/{roomId}")
    VoiceRoomResponse getRoom(UUID roomId, @Nullable @QueryValue String expand) {
        return rooms.getRoom(roomId, "speakers".equalsIgnoreCase(expand));
    }

    @Patch("/{roomId}")
    VoiceRoomResponse updateRoom(UUID roomId, @CurrentUser UUID userId, @Body @Valid UpdateVoiceRoomRequest request) {
        return rooms.updateRoom(roomId, userId, request);
    }

    @Delete("/{roomId}")
    @Status(HttpStatus.NO_CONTENT)
    void closeRoom(UUID roomId, @CurrentUser UUID userId) {
        rooms.closeRoom(roomId, userId);
    }

    @Post("/{roomId}/transfer-host")
    @Status(HttpStatus.NO_CONTENT)
    void transferHost(UUID roomId, @CurrentUser UUID userId, @Body @Valid TransferHostRequest request) {
        rooms.transferHost(roomId, userId, request.toUserId());
    }

    @Post("/{roomId}/keepalive")
    @Status(HttpStatus.NO_CONTENT)
    void keepalive(UUID roomId, @CurrentUser UUID userId) {
        rooms.keepalive(roomId, userId);
    }

    @Serdeable.Deserializable
    record InviteCandidates(@NotNull
                            @Size(max = 100) List<@NotNull UUID> recipientIds) {}

    @Post("/{roomId}/invite-candidates")
    HttpResponse<List<UUID>> roomInviteCandidates(UUID roomId, @CurrentUser UUID userId,
                                                 @Body @Valid InviteCandidates request) {
        return HttpResponse.ok(rooms.roomInviteCandidates(roomId, userId, request.recipientIds()))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store");
    }

    @Post("/{roomId}/invites")
    @Status(HttpStatus.NO_CONTENT)
    void inviteUser(UUID roomId, @CurrentUser UUID userId, @Body @Valid InviteToRoomRequest request) {
        rooms.inviteUserToRoom(roomId, userId, request.targetUserId());
    }

    @Post("/{roomId}/chat-invites")
    HttpResponse<Void> inviteChat(UUID roomId, @CurrentUser UUID userId, @Body @Valid ChatRoomInviteRequest request) {
        try {
            rooms.inviteUserToChat(roomId, userId, request);
            return HttpResponse.noContent();
        } catch (HttpClientResponseException error) {
            // Do not expose internal credentials or error bodies. Known refusals are safe to relay.
            var status = switch (error.getStatus()) {
                case BAD_REQUEST, FORBIDDEN, NOT_FOUND, CONFLICT, TOO_MANY_REQUESTS -> error.getStatus();
                default -> HttpStatus.SERVICE_UNAVAILABLE;
            };
            var response = HttpResponse.<Void>status(status);
            if (status == HttpStatus.TOO_MANY_REQUESTS) {
                if (error.getResponse().getBody(JsonNode.class)
                        .filter(JsonNode::isObject)
                        .map(body -> body.get("type"))
                        .filter(JsonNode::isString)
                        .map(JsonNode::getStringValue)
                        .filter("urn:SadaFM:user:problem:room-invitation-already-sent"::equals)
                        .isPresent()) {
                    throw ProblemType.ROOM_INVITATION_ALREADY_SENT.because("An invitation already exists for this room");
                }
                var retryAfter = error.getResponse().getHeaders().get(HttpHeaders.RETRY_AFTER);
                if (retryAfter != null) response.header(HttpHeaders.RETRY_AFTER, retryAfter);
            }
            return response;
        } catch (HttpClientException unavailable) {
            // Timeout can mean the transaction committed but acknowledgement was lost.
            return HttpResponse.status(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    @Get("/presence/{userId}")
    UserLivePresenceResponse getUserPresence(UUID userId) {
        return roomPresence.getUserPresence(userId);
    }

    @Post("/presence/batch")
    List<UserLivePresenceResponse> getBatchPresence(@Body @Valid BatchPresenceRequest request) {
        return roomPresence.getBatchPresence(request.userIds());
    }
}

