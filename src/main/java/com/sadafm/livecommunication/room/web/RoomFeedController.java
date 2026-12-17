package com.sadafm.livecommunication.room.web;

import com.sadafm.livecommunication.room.dto.response.RoomFeedEvent;
import com.sadafm.livecommunication.room.dto.response.RoomAvailabilityResponse;
import com.sadafm.livecommunication.room.domain.RoomFeedEventType;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import com.sadafm.livecommunication.room.service.RoomFeed;
import com.sadafm.livecommunication.room.service.RoomPresenceService;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.security.CurrentUser;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.util.StringUtils;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.sse.Event;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.validation.Validated;
import jakarta.inject.Named;
import jakarta.validation.constraints.Size;
import reactor.core.Disposable;
import reactor.core.publisher.BufferOverflowStrategy;
import reactor.core.publisher.ConnectableFlux;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadLocalRandom;

@Controller("/api/v1/voice-rooms/feed")
@Secured(SecurityRule.IS_AUTHENTICATED)
@Validated
class RoomFeedController {

    /** How far behind a hallway may fall before it is cut off: it reconnects and starts from a fresh list. */
    private static final int MAX_BACKLOG = 256;
    /** Keeps URL length, DB bind count and per-viewer Redis batch bounded. */
    private static final int MAX_AVAILABILITY_ROOMS = 64;
    private static final int MAX_AVAILABILITY_QUERY_LENGTH = MAX_AVAILABILITY_ROOMS * 37;
    /** Proxies close a stream that stays silent; a ping now and then keeps it open. */
    private static final Duration PING_EVERY = Duration.ofSeconds(20);
    // Keep silent invite streams below the client's 45s idle timeout. Jitter spreads idle reads.
    private static final long AVAILABILITY_RECHECK_MIN_SECONDS = 30;
    private static final long AVAILABILITY_RECHECK_MAX_SECONDS = 36;

    private final RoomFeed feed;
    private final VoiceRoomService rooms;
    private final RoomPresenceService roomPresence;
    private final Scheduler blocking;

    RoomFeedController(RoomFeed feed, VoiceRoomService rooms, RoomPresenceService roomPresence,
                       @Named(TaskExecutors.BLOCKING) ExecutorService executor) {
        this.feed = feed;
        this.rooms = rooms;
        this.roomPresence = roomPresence;
        this.blocking = Schedulers.fromExecutor(executor);
    }

    /**
     * The hallway's live view of the open rooms (server-sent events): the open rooms first, then a message whenever a room opens, changes,
     * closes or its numbers move. One request is all a hallway needs, and a reconnect starts again from a fresh list.
     */
    @Get(produces = MediaType.TEXT_EVENT_STREAM)
    Flux<Event<?>> watch(@CurrentUser UUID userId, @Nullable @QueryValue @Size(max = 10) String targetLanguage,
                         @Nullable @QueryValue @Size(min = 1, max = MAX_AVAILABILITY_QUERY_LENGTH) String availabilityRoomIds) {
        if (availabilityRoomIds != null) {
            return watchAvailability(userId, parseRoomIds(availabilityRoomIds));
        }
        String filter = StringUtils.trimToNull(targetLanguage);
        Flux<RoomFeedEvent> listThenChanges = Flux.defer(() -> {
            Set<UUID> matchingRoomIds = ConcurrentHashMap.newKeySet();
            // Rooms this user was removed from: hidden from the snapshot and from every later event,
            // so a live update cannot put a banned room back on their list.
            Set<UUID> bannedRoomIds = ConcurrentHashMap.newKeySet();
            // Listen before reading the list, so a room that opens in between is replayed after it instead of being lost.
            ConnectableFlux<RoomFeedEvent> missed = Flux.from(feed.changes()).replay(MAX_BACKLOG);
            Disposable listening = missed.connect();
            return Mono.fromCallable(() -> {
                        List<VoiceRoomResponse> open = rooms.openRooms(filter);
                        bannedRoomIds.addAll(roomPresence.bannedRoomIds(userId, open.stream().map(VoiceRoomResponse::id).toList()));
                        List<VoiceRoomResponse> visible = open.stream()
                                .filter(room -> !bannedRoomIds.contains(room.id()))
                                .toList();
                        visible.forEach(room -> matchingRoomIds.add(room.id()));
                        return RoomFeedEvent.snapshot(visible);
                    })
                    .subscribeOn(blocking)
                    .concatWith(missed.filter(event -> matchesFilter(event, filter, matchingRoomIds, bannedRoomIds)))
                    .doFinally(signal -> listening.dispose());
        });
        Flux<Event<?>> pings = Flux.interval(PING_EVERY).map(tick -> Event.of("").name("ping"));
        return Flux.merge(listThenChanges.map(Event::of), pings).onBackpressureBuffer(MAX_BACKLOG, BufferOverflowStrategy.ERROR);
    }

    /**
     * The same authenticated feed, but exact-ID snapshots instead of full directory objects.
     * Refresh on relevant lifecycle events and this viewer's access changes. Reconcile periodically
     * because Redis pub/sub is best effort.
     * Each snapshot uses one indexed DB read and at most one pipelined Redis visibility read.
     */
    private Flux<Event<?>> watchAvailability(UUID userId, List<UUID> roomIds) {
        Set<UUID> watched = Set.copyOf(roomIds);
        Flux<Long> roomChanges = Flux.from(feed.changes())
                .filter(event -> event.roomId() != null && watched.contains(event.roomId())
                        && (event.type() == RoomFeedEventType.ROOM_CLOSED || event.type() == RoomFeedEventType.ROOM_OPENED
                            || event.type() == RoomFeedEventType.ROOM_UPDATED))
                .map(event -> 0L);
        Flux<Long> accessChanges = Flux.from(feed.accessChanges())
                .filter(event -> userId.equals(event.viewerId()) && watched.contains(event.roomId()))
                .map(event -> 0L);
        Duration recheck = Duration.ofSeconds(ThreadLocalRandom.current().nextLong(
                AVAILABILITY_RECHECK_MIN_SECONDS, AVAILABILITY_RECHECK_MAX_SECONDS + 1));
        // Subscribe to both invalidation sources before reading the first authoritative snapshot.
        // Serialize reads and keep only the latest pending trigger.
        return Flux.merge(roomChanges, accessChanges, Flux.interval(recheck), Mono.just(0L))
                .onBackpressureLatest()
                .concatMap(ignored -> Mono.fromCallable(() -> {
                    List<UUID> open = rooms.activeRoomIds(roomIds);
                    Set<UUID> banned = roomPresence.bannedRoomIds(userId, open);
                    Set<UUID> available = new HashSet<>(open);
                    available.removeAll(banned);
                    return RoomAvailabilityResponse.snapshot(roomIds, roomIds.stream().filter(available::contains).toList());
                }).subscribeOn(blocking), 1)
                .<Event<?>>map(Event::of);
    }

    private static List<UUID> parseRoomIds(String input) {
        var values = input.split(",", -1);
        if (values.length == 0 || values.length > MAX_AVAILABILITY_ROOMS) {
            throw ProblemType.INVALID_INPUT.because("Too many room IDs");
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (String value : values) {
            try {
                UUID id = UUID.fromString(value);
                if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
                ids.add(id);
            } catch (IllegalArgumentException invalid) {
                throw ProblemType.INVALID_INPUT.because("Invalid room ID");
            }
        }
        return List.copyOf(ids);
    }

    private static boolean matchesFilter(RoomFeedEvent event, @Nullable String filter, Set<UUID> matchingRoomIds, Set<UUID> bannedRoomIds) {
        if (event.roomId() != null && bannedRoomIds.contains(event.roomId())) {
            return false;
        }
        return switch (event.type()) {
            case ROOM_OPENED, ROOM_UPDATED -> {
                VoiceRoomResponse room = event.room();
                if (room != null && (filter == null || filter.equalsIgnoreCase(room.targetLanguage()))) {
                    matchingRoomIds.add(room.id());
                    yield true;
                }
                if (event.roomId() != null) {
                    matchingRoomIds.remove(event.roomId());
                }
                yield false;
            }
            case ROOM_CLOSED -> event.roomId() != null && (matchingRoomIds.remove(event.roomId()) || filter == null);
            case ROOM_STATS -> filter == null || (event.roomId() != null && matchingRoomIds.contains(event.roomId()));
            case ROOM_ENGAGEMENT -> event.roomId() != null && matchingRoomIds.contains(event.roomId());
            case SNAPSHOT -> true;
        };
    }
}

