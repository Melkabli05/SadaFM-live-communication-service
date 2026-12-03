package com.sadafm.livecommunication.participant.dto;

import com.sadafm.livecommunication.participant.dto.response.ParticipantResponse;
import com.sadafm.livecommunication.participant.domain.Participant;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

import java.util.List;

@Mapper(componentModel = MappingConstants.ComponentModel.JAKARTA, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ParticipantMapper {

    ParticipantResponse toResponse(Participant participant);

    List<ParticipantResponse> toParticipantResponses(List<Participant> participants);
}
