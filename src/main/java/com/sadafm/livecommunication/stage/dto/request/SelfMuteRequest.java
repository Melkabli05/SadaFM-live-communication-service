package com.sadafm.livecommunication.stage.dto.request;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable.Deserializable
public record SelfMuteRequest(boolean muted) {
}
