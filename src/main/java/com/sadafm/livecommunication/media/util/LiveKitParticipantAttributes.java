package com.sadafm.livecommunication.media.util;

import com.sadafm.livecommunication.room.domain.RoomAuthority;
import io.micronaut.core.annotation.Nullable;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

public final class LiveKitParticipantAttributes {

    private static final int MAX_AVATAR_URL_LENGTH = 256;

    private LiveKitParticipantAttributes() {}

    public static Map<String, String> create(
            RoomAuthority authority,
            String position,
            @Nullable String displayName,
            @Nullable String avatarUrl,
            @Nullable Long seatJoinedAtMillis) {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("authority", authority.name());
        attributes.put("position", position);
        if (displayName != null && !displayName.isBlank()) {
            attributes.put("displayName", displayName);
        }
        String safeAvatarUrl = sanitizeAvatarUrl(avatarUrl);
        if (safeAvatarUrl != null) {
            attributes.put("avatarUrl", safeAvatarUrl);
        }
        if (seatJoinedAtMillis != null) {
            attributes.put("seatJoinedAt", Long.toString(seatJoinedAtMillis));
        }
        return Map.copyOf(attributes);
    }

    @Nullable
    private static String sanitizeAvatarUrl(@Nullable String avatarUrl) {
        if (avatarUrl == null) {
            return null;
        }
        String trimmed = avatarUrl.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_AVATAR_URL_LENGTH) {
            return null;
        }
        try {
            String scheme = URI.create(trimmed).getScheme();
            return ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) ? trimmed : null;
        } catch (IllegalArgumentException _) {
            return null;
        }
    }
}
