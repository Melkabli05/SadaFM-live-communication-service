package com.sadafm.livecommunication.media.service.impl;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.google.protobuf.InvalidProtocolBufferException;
import com.sadafm.livecommunication.media.service.LiveKitWebhookService;
import com.sadafm.livecommunication.participant.service.ParticipantService;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import io.livekit.server.WebhookReceiver;
import jakarta.inject.Singleton;
import livekit.LivekitWebhook.WebhookEvent;
import lombok.RequiredArgsConstructor;

import java.util.Optional;
import java.util.UUID;

@Singleton
@RequiredArgsConstructor
class LiveKitWebhookServiceImpl implements LiveKitWebhookService {

    private final WebhookReceiver receiver;
    private final ParticipantService participants;
    private final VoiceRoomService rooms;

    @Override
    public void handle(String body, String authorizationHeader) {
        WebhookEvent event = verify(body, authorizationHeader);
        if ("room_finished".equals(event.getEvent())) {
            MediaParticipant.parseId(event.getRoom().getName()).ifPresent(rooms::closeRoomIfActive);
            return;
        }
        // Not one of our voice rooms or not one of our users: nothing to do.
        MediaParticipant.of(event).ifPresent(who -> {
            switch (event.getEvent()) {
                case "participant_left" -> participants.handleMediaDisconnected(who.roomId(), who.userId());
                case "participant_joined" -> participants.handleMediaConnected(who.roomId(), who.userId());
                default -> { /* other events are not needed */ }
            }
        });
    }

    private WebhookEvent verify(String body, String authorizationHeader) {
        try {
            return receiver.receive(body, authorizationHeader);
        } catch (Exception e) {
            if (e instanceof InvalidProtocolBufferException) {
                throw ProblemType.INVALID_INPUT.because("Invalid LiveKit webhook payload");
            }
            if (e instanceof JWTVerificationException || e instanceof IllegalArgumentException) {
                throw ProblemType.INVALID_WEBHOOK_SIGNATURE.because("Invalid LiveKit webhook signature");
            }
            throw new IllegalStateException("LiveKit webhook processing failed", e);
        }
    }

    /** The room and user a LiveKit event is about, if both are ours: LiveKit names rooms and identities with our UUIDs. */
    private record MediaParticipant(UUID roomId, UUID userId) {

        static Optional<MediaParticipant> of(WebhookEvent event) {
            return parseId(event.getRoom().getName())
                    .flatMap(roomId -> parseId(event.getParticipant().getIdentity()).map(userId -> new MediaParticipant(roomId, userId)));
        }

        private static Optional<UUID> parseId(String value) {
            try {
                return Optional.of(UUID.fromString(value));
            } catch (IllegalArgumentException _) {
                return Optional.empty();
            }
        }
    }
}
