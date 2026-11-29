package com.sadafm.livecommunication.dto.request;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable.Deserializable
public record SelfMuteRequest(boolean muted) {
}
