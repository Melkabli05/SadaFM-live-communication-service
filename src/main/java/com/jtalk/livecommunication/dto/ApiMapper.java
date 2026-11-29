package com.sadafm.livecommunication.dto;

import com.sadafm.livecommunication.dto.response.ParticipantResponse;
import com.sadafm.livecommunication.dto.response.StageResponse;
import com.sadafm.livecommunication.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.domain.entity.VoiceRoom;
import com.sadafm.livecommunication.domain.model.Participant;
import com.sadafm.livecommunication.domain.model.RoomLiveStats;
import com.sadafm.livecommunication.domain.model.StageState;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/**
 * Domain <-> API mappings, generated at compile time by MapStruct. A DTO field with no source fails the build
 * ({@code unmappedTargetPolicy = ERROR}) instead of silently going out empty.
 */
@Mapper(componentModel = MappingConstants.ComponentModel.JAKARTA, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ApiMapper {

    /** Room metadata (PostgreSQL) merged with its real-time numbers (Redis). */
    @Mapping(target = "host", ignore = true)
    @Mapping(target = "speakerProfiles", ignore = true)
    @Mapping(target = "participantProfiles", ignore = true)
    VoiceRoomResponse toResponse(VoiceRoom room, RoomLiveStats live);

    ParticipantResponse toResponse(Participant participant);

    List<ParticipantResponse> toParticipantResponses(List<Participant> participants);

    StageResponse toResponse(StageState state);
}
