package com.sadafm.livecommunication.room.dto.response;

import com.sadafm.livecommunication.room.domain.Engagement;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

/** Discovery-safe status only. Room content, answers, votes and identities stay in the room. */
@Serdeable
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RoomDirectoryEngagement(long revision, @Nullable Engagement.Mode activity,
                                      boolean pollOpen, @Nullable Long pollEndsAt) {}
