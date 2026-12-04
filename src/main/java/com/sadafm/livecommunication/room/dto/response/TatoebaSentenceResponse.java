package com.sadafm.livecommunication.room.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

@Serdeable
@JsonIgnoreProperties(ignoreUnknown = true)
public record TatoebaSentenceResponse(@Nullable List<Sentence> data) {
    @Serdeable
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Sentence(long id, @Nullable String text, @Nullable String license, @Nullable String owner,
                           @JsonProperty("is_unapproved") boolean unapproved) {}
}
