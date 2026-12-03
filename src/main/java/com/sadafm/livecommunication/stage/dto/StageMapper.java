package com.sadafm.livecommunication.stage.dto;

import com.sadafm.livecommunication.stage.dto.response.StageResponse;
import com.sadafm.livecommunication.stage.domain.StageState;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.JAKARTA, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface StageMapper {

    StageResponse toResponse(StageState state);
}
