package com.sadafm.livecommunication.room.service.impl;

import com.sadafm.livecommunication.room.domain.RoomLiveStats;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.domain.VoiceRoomStatus;
import com.sadafm.livecommunication.room.dto.RoomMapper;
import com.sadafm.livecommunication.room.dto.response.RoomDirectoryEngagement;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.repository.EngagementRepository;
import com.sadafm.livecommunication.room.repository.LiveStatsRepository;
import com.sadafm.livecommunication.room.repository.VoiceRoomRepository;
import io.micronaut.cache.annotation.Cacheable;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.data.model.CursoredPageable;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Sort;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.sadafm.livecommunication.shared.config.CommunicationConstants.MAX_PAGE_SIZE;

@Singleton
@Slf4j
@RequiredArgsConstructor
class RoomFeedQueryService {

    private static final String FEED_CACHE = "room-feed";
    private static final Sort NEWEST_FIRST = Sort.of(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final VoiceRoomRepository rooms;
    private final LiveStatsRepository liveStats;
    private final RoomMapper mapper;
    private final EngagementRepository engagement;
    private final SpeakerProfileExpander speakerExpander;

    @Cacheable(value = FEED_CACHE, parameters = {"targetLanguage", "size", "afterCreatedAt", "afterId", "expandSpeakers"}, atomic = true)
    CachedRoomPage listActiveRooms(
            @Nullable String targetLanguage,
            int size,
            @Nullable Instant afterCreatedAt,
            @Nullable UUID afterId,
            boolean expandSpeakers) {
        CursoredPage<VoiceRoomResponse> page = loadFeed(targetLanguage, size, afterCreatedAt, afterId);
        if (!expandSpeakers || page.isEmpty()) {
            return new CachedRoomPage(page);
        }
        return new CachedRoomPage(CursoredPage.of(
                speakerExpander.expandAll(page.getContent()), page.getPageable(), page.getCursors(), null));
    }

    // Cache the page as an ordinary value, not as an Iterable that Micronaut tries to convert.
    record CachedRoomPage(CursoredPage<VoiceRoomResponse> page) {
    }

    List<VoiceRoomResponse> openRooms(@Nullable String targetLanguage) {
        return speakerExpander.expandAll(loadFeed(targetLanguage, MAX_PAGE_SIZE, null, null).getContent());
    }

    private CursoredPage<VoiceRoomResponse> loadFeed(
            @Nullable String targetLanguage,
            int size,
            @Nullable Instant afterCreatedAt,
            @Nullable UUID afterId) {
        CursoredPageable pageable = afterCreatedAt == null || afterId == null
                ? CursoredPageable.from(size, NEWEST_FIRST)
                : CursoredPageable.from(0, Pageable.Cursor.of(afterCreatedAt, afterId), Pageable.Mode.CURSOR_NEXT,
                        size, NEWEST_FIRST, false);
        CursoredPage<VoiceRoom> page = targetLanguage == null || targetLanguage.isBlank()
                ? rooms.findByStatus(VoiceRoomStatus.ACTIVE, pageable)
                : rooms.findByStatusAndTargetLanguage(VoiceRoomStatus.ACTIVE, targetLanguage, pageable);
        List<UUID> roomIds = page.getContent().stream().map(VoiceRoom::id).toList();
        Map<UUID, RoomLiveStats> stats = liveStats.find(roomIds);
        var summaries = directorySummaries(roomIds);
        return page.map(room -> mapper.toResponse(room, stats.get(room.id()), summaries.get(room.id())));
    }
    private Map<UUID, RoomDirectoryEngagement> directorySummaries(List<UUID> ids) {
        try {
            return engagement.directorySummaries(ids);
        } catch (RuntimeException e) {
            log.warn("Room discovery could not fetch engagement status", e);
            return Map.of();
        }
    }

}
