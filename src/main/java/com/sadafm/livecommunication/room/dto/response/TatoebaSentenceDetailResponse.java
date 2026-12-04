package com.sadafm.livecommunication.room.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

@Serdeable
@JsonIgnoreProperties(ignoreUnknown = true)
public record TatoebaSentenceDetailResponse(@Nullable Sentence data) {
    @Serdeable
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Sentence(long id, @Nullable String license, @Nullable String owner,
                           @JsonProperty("is_unapproved") boolean unapproved) {}
}
