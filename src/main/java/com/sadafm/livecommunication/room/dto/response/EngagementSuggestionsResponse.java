package com.sadafm.livecommunication.room.dto.response;

import com.sadafm.livecommunication.room.domain.Engagement.ContentProvider;
import com.sadafm.livecommunication.room.domain.Engagement.Mode;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

@Serdeable
public record EngagementSuggestionsResponse(List<Suggestion> suggestions) {
    @Serdeable
    public record Suggestion(String id, Mode mode, String text, ContentProvider provider,
                             String sourceUrl, String attribution, @Nullable String reference,
                             @Nullable String contributor) {}
}
