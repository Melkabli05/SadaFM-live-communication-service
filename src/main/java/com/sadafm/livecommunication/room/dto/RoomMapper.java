package com.sadafm.livecommunication.room.dto;

import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

/** Room mapping, generated at compile time by MapStruct. A DTO field with no source fails the build instead of silently going out empty. */
@Mapper(componentModel = MappingConstants.ComponentModel.JAKARTA, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface RoomMapper {

    /** Room metadata (PostgreSQL) merged with its real-time numbers (Redis). */
    @Mapping(target = "host", ignore = true)
    @Mapping(target = "speakerProfiles", ignore = true)
    @Mapping(target = "participantProfiles", ignore = true)
    VoiceRoomResponse toResponse(VoiceRoom room, RoomLiveStats live);
}
