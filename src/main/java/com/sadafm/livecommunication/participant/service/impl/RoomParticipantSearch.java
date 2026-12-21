package com.sadafm.livecommunication.participant.service.impl;

import com.sadafm.livecommunication.participant.domain.AudiencePage;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.participant.repository.RosterRepository;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import io.micronaut.core.annotation.Nullable;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

final class RoomParticipantSearch {
    private static final int PAGE_SIZE = 20;
    private static final int NO_MATCH = 3;

    private RoomParticipantSearch() {
    }

    static AudiencePage page(VoiceRoom room, RosterRepository.Roster roster, List<UUID> candidates,
                             Map<UUID, RoomSpeakerSummary> profiles, @Nullable UUID cursor, String query) {
        String term = query.strip().toLowerCase(Locale.ROOT);
        var stage = new HashSet<>(roster.speakers());
        var hits = candidates.stream()
                .map(profiles::get)
                .filter(Objects::nonNull)
                .map(profile -> new Hit(profile, Math.min(rank(profile.displayName(), term), rank(profile.username(), term))))
                .filter(hit -> hit.rank() != NO_MATCH)
                .sorted(Comparator.comparingInt(Hit::rank).thenComparing(hit -> hit.profile().id()))
                .toList();

        int start = 0;
        if (cursor != null) {
            while (start < hits.size() && !hits.get(start).profile().id().equals(cursor)) {
                start++;
            }
            if (start == hits.size()) {
                return new AudiencePage(List.of(), false, null, true);
            }
            start++;
        }

        int end = Math.min(start + PAGE_SIZE, hits.size());
        var items = hits.subList(start, end).stream().map(hit -> {
            var profile = hit.profile();
            var id = profile.id();
            return new ParticipantPreview(id, profile.displayName(), profile.avatarUrl(), profile.nativeLanguage(),
                    roster.reconnecting().contains(id), profile.username(), room.roleOf(id, stage.contains(id)));
        }).toList();
        boolean more = end < hits.size();
        return new AudiencePage(items, more, more ? items.getLast().userId() : null, true);
    }

    private static int rank(@Nullable String value, String term) {
        if (value == null || value.isBlank()) {
            return NO_MATCH;
        }
        var normalized = value.strip().toLowerCase(Locale.ROOT);
        if (normalized.equals(term)) return 0;
        if (normalized.startsWith(term)) return 1;
        return normalized.contains(term) ? 2 : NO_MATCH;
    }

    private record Hit(RoomSpeakerSummary profile, int rank) {
    }
}
