package com.sadafm.livecommunication.participant.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sadafm.livecommunication.chat.domain.ChatState;
import com.sadafm.livecommunication.room.domain.Engagement;
import com.sadafm.livecommunication.stage.domain.StageInviteInfo;
import com.sadafm.livecommunication.stage.dto.response.QueueEntryResponse;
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
        ChatState chat,
        @Nullable Engagement.Snapshot engagement,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Nullable List<QueueEntryResponse> queue) {

    public RoomJoinSnapshot(List<ParticipantPreview> speakers, long audienceCount, AudiencePage audience,
                            List<UUID> handRaiseQueue, List<ParticipantPreview> handRaiseProfiles,
                            List<UUID> hostMuted, List<UUID> moderators, ChatState chat) {
        this(speakers, audienceCount, audience, handRaiseQueue, handRaiseProfiles, hostMuted, moderators,
                null, null, chat, null, null);
    }

    public RoomJoinSnapshot(List<ParticipantPreview> speakers, long audienceCount, AudiencePage audience,
                            List<UUID> handRaiseQueue, List<ParticipantPreview> handRaiseProfiles,
                            List<UUID> hostMuted, List<UUID> moderators, @Nullable List<UUID> pendingInvites,
                            ChatState chat) {
        this(speakers, audienceCount, audience, handRaiseQueue, handRaiseProfiles, hostMuted, moderators,
                pendingInvites, null, chat, null, null);
    }

    public RoomJoinSnapshot(List<ParticipantPreview> speakers, long audienceCount, AudiencePage audience,
                            List<UUID> handRaiseQueue, List<ParticipantPreview> handRaiseProfiles,
                            List<UUID> hostMuted, List<UUID> moderators, @Nullable List<UUID> pendingInvites,
                            @Nullable List<StageInviteInfo> pendingInviteDetails, ChatState chat) {
        this(speakers, audienceCount, audience, handRaiseQueue, handRaiseProfiles, hostMuted, moderators,
                pendingInvites, pendingInviteDetails, chat, null, null);
    }

    public RoomJoinSnapshot(List<ParticipantPreview> speakers, long audienceCount, AudiencePage audience,
                            List<UUID> handRaiseQueue, List<ParticipantPreview> handRaiseProfiles,
                            List<UUID> hostMuted, List<UUID> moderators, @Nullable List<UUID> pendingInvites,
                            @Nullable List<StageInviteInfo> pendingInviteDetails, ChatState chat,
                            @Nullable Engagement.Snapshot engagement) {
        this(speakers, audienceCount, audience, handRaiseQueue, handRaiseProfiles, hostMuted, moderators,
                pendingInvites, pendingInviteDetails, chat, engagement, null);
    }
}
