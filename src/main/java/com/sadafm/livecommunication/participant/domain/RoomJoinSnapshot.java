package com.sadafm.livecommunication.participant.domain;

import com.sadafm.livecommunication.chat.domain.ChatState;
import com.sadafm.livecommunication.stage.domain.StageInviteInfo;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Serdeable
public record RoomJoinSnapshot(
        List<ParticipantPreview> speakers,
        long audienceCount,
        AudiencePage audience,
        List<UUID> handRaiseQueue,
        List<ParticipantPreview> handRaiseProfiles,
        List<UUID> hostMuted,
        List<UUID> moderators,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<UUID> pendingInvites,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<StageInviteInfo> pendingInviteDetails,
        ChatState chat) {

    public RoomJoinSnapshot(List<ParticipantPreview> speakers, long audienceCount, AudiencePage audience,
                            List<UUID> handRaiseQueue, List<ParticipantPreview> handRaiseProfiles,
                            List<UUID> hostMuted, List<UUID> moderators, ChatState chat) {
        this(speakers, audienceCount, audience, handRaiseQueue, handRaiseProfiles, hostMuted, moderators, null, null, chat);
    }

    public RoomJoinSnapshot(List<ParticipantPreview> speakers, long audienceCount, AudiencePage audience,
                            List<UUID> handRaiseQueue, List<ParticipantPreview> handRaiseProfiles,
                            List<UUID> hostMuted, List<UUID> moderators,
                            @Nullable List<UUID> pendingInvites, ChatState chat) {
        this(speakers, audienceCount, audience, handRaiseQueue, handRaiseProfiles, hostMuted, moderators, pendingInvites, null, chat);
    }
}