package com.sadafm.livecommunication.room.dto.response;

import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Room metadata (PostgreSQL) merged with its real-time numbers (Redis). Empty lists stay in the payload. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Serdeable
public record VoiceRoomResponse(
        UUID id,
        String title,
        String topic,
        UUID hostId,
        String targetLanguage,
        String nativeLanguage,
        int maxStageSeats,
        VoiceRoomStatus status,
        Instant createdAt,
        List<UUID> speakers,
        long participantCount,
        long handRaiseCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable RoomSpeakerSummary host,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<RoomSpeakerSummary> speakerProfiles,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<RoomSpeakerSummary> participantProfiles,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable RoomDirectoryEngagement engagement) {

    public VoiceRoomResponse(
            UUID id,
            String title,
            String topic,
            UUID hostId,
            String targetLanguage,
            String nativeLanguage,
            int maxStageSeats,
            VoiceRoomStatus status,
            Instant createdAt,
            List<UUID> speakers,
            long participantCount,
            long handRaiseCount) {
        this(id, title, topic, hostId, targetLanguage, nativeLanguage, maxStageSeats, status,
                createdAt, speakers, participantCount, handRaiseCount, null, null, null, null);
    }

    public VoiceRoomResponse(
            UUID id, String title, String topic, UUID hostId, String targetLanguage, String nativeLanguage,
            int maxStageSeats, VoiceRoomStatus status, Instant createdAt, List<UUID> speakers,
            long participantCount, long handRaiseCount, @Nullable RoomSpeakerSummary host,
            @Nullable List<RoomSpeakerSummary> speakerProfiles, @Nullable List<RoomSpeakerSummary> participantProfiles) {
        this(id, title, topic, hostId, targetLanguage, nativeLanguage, maxStageSeats, status, createdAt,
                speakers, participantCount, handRaiseCount, host, speakerProfiles, participantProfiles, null);
    }

    public VoiceRoomResponse withEngagement(@Nullable RoomDirectoryEngagement summary) {
        return new VoiceRoomResponse(id, title, topic, hostId, targetLanguage, nativeLanguage, maxStageSeats, status,
                createdAt, speakers, participantCount, handRaiseCount, host, speakerProfiles, participantProfiles, summary);
    }

    public VoiceRoomResponse withProfiles(@Nullable RoomSpeakerSummary host,
                                          @Nullable List<RoomSpeakerSummary> speakerProfiles) {
        return withProfiles(host, speakerProfiles, null);
    }

    public VoiceRoomResponse withProfiles(@Nullable RoomSpeakerSummary host,
                                          @Nullable List<RoomSpeakerSummary> speakerProfiles,
                                          @Nullable List<RoomSpeakerSummary> participantProfiles) {
        return new VoiceRoomResponse(id, title, topic, hostId, targetLanguage, nativeLanguage, maxStageSeats,
                status, createdAt, speakers, participantCount, handRaiseCount, host, speakerProfiles, participantProfiles, engagement);
    }
}
