package com.sadafm.livecommunication.room.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

@Serdeable
@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenTriviaResponse(@JsonProperty("response_code") int responseCode,
                                @Nullable List<Question> results) {
    @Serdeable
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Question(@Nullable String question) {}
}
