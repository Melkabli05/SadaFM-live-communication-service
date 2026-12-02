package com.sadafm.livecommunication.presence.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Serdeable
public record PresenceChange(long participantCount, long audienceCount, List<UUID> joined, List<UUID> left) {
}
