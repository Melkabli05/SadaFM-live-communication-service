package com.sadafm.livecommunication.media.util;

import com.sadafm.livecommunication.room.domain.RoomAuthority;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LiveKitParticipantAttributesTest {

    @Test
    void includesParticipantDetailsAndNormalizesAnHttpAvatarUrl() {
        Map<String, String> attributes = LiveKitParticipantAttributes.create(
                RoomAuthority.HOST, "ON_STAGE", "Nadia", " https://cdn.example.com/avatar.png ", 123L);

        assertEquals(Map.of(
                "authority", "HOST",
                "position", "ON_STAGE",
                "displayName", "Nadia",
                "avatarUrl", "https://cdn.example.com/avatar.png",
                "seatJoinedAt", "123"), attributes);
    }

    @Test
    void omitsBlankNamesAndUnsupportedAvatarSchemes() {
        Map<String, String> attributes = LiveKitParticipantAttributes.create(
                RoomAuthority.MEMBER, "AUDIENCE", "  ", "javascript:alert(1)", null);

        assertEquals(Map.of("authority", "MEMBER", "position", "AUDIENCE"), attributes);
    }

    @Test
    void returnsAnImmutableAttributeMap() {
        Map<String, String> attributes = LiveKitParticipantAttributes.create(
                RoomAuthority.MODERATOR, "ON_STAGE", null, null, null);

        assertThrows(UnsupportedOperationException.class, () -> attributes.put("position", "AUDIENCE"));
    }
}
