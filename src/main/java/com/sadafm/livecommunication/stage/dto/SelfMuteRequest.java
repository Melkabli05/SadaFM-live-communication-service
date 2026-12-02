package com.sadafm.livecommunication.stage.dto;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable.Deserializable
public record SelfMuteRequest(boolean muted) {
}
