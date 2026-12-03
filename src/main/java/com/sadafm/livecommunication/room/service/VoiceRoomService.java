package com.sadafm.livecommunication.room.service;

import com.sadafm.livecommunication.participant.dto.response.RoomSessionResponse;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.dto.request.CreateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.request.UpdateVoiceRoomRequest;
import com.sadafm.livecommunication.room.dto.response.UserLivePresenceResponse;
import com.sadafm.livecommunication.room.dto.response.VoiceRoomResponse;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.validation.Validated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Room lifecycle (create, update, close), active-room validation and keyset-paginated discovery. */
@Validated
public interface VoiceRoomService {

    /** Creates the room, seats the host on the stage and returns the host's session. */
    RoomSessionResponse createRoom(@NonNull UUID hostId, @Valid @NotNull CreateVoiceRoomRequest request);

    CursoredPage<VoiceRoomResponse> listActiveRooms(@Nullable String targetLanguage, int size, @Nullable Instant afterCreatedAt, @Nullable UUID afterId, boolean expandSpeakers);

    /** Open rooms filtered by optional targetLanguage, with speaker and host summaries expanded for the hallway feed. */
    List<VoiceRoomResponse> openRooms(@Nullable String targetLanguage);

    /** The ids of {@code roomIds} the user is banned from (removed by a host): those rooms must not be shown to them. */
    Set<UUID> bannedRoomIds(@NonNull UUID userId, @NonNull Collection<UUID> roomIds);

    VoiceRoomResponse getRoom(@NonNull UUID roomId, boolean expandSpeakers);

    /** Host-only partial update. Lowering the seat count never evicts anyone; seats just stay unavailable until freed. */
    VoiceRoomResponse updateRoom(@NonNull UUID roomId, @NonNull UUID requesterId, @Valid @NotNull UpdateVoiceRoomRequest request);

    /** Host-only. Marks the room closed; Redis state and the LiveKit room are cleaned up after the commit. */
    void closeRoom(@NonNull UUID roomId, @NonNull UUID requesterId);

    /** The ids of the open rooms the person hosts (a host runs one at a time, but a deletion must not rely on it). */
    List<UUID> activeRoomIdsHostedBy(@NonNull UUID hostId);

    /**
     * Makes {@code toUserId} the host of the room, if {@code fromHostId} still is: for when the host's account is gone and someone who was
     * on the stage takes over. Everyone is told who hosts it now. A room that has already been handed over, or closed, is left alone.
     */
    void handOverRoom(@NonNull UUID roomId, @NonNull UUID fromHostId, @NonNull UUID toUserId);

    /**
     * Explicit host-initiated transfer: the current host passes control to any active participant in the room.
     * The caller must be the host; the target must be a participant (not necessarily on stage).
     */
    void transferHost(@NonNull UUID roomId, @NonNull UUID currentHostId, @NonNull UUID toUserId);

    void handleHostExit(@NonNull UUID roomId, @NonNull UUID hostId, @Nullable UUID successorUserId, boolean abruptExpiry);

    /** The ids of the rooms that are open right now. */
    List<UUID> openRoomIds();

    /** Erases every room the person ever hosted, closed ones included: a deleted account leaves no titles or topics behind. */
    void eraseRoomsHostedBy(@NonNull UUID hostId);

    /** The room if it exists and is open; for callers (webhooks) that must not fail on a room that was just closed. */
    Optional<VoiceRoom> findActiveRoom(@NonNull UUID roomId);

    /** Shared by the other services so a missing or closed room is always the same 404. */
    VoiceRoom getRequiredActiveRoom(@NonNull UUID roomId);

    RoomSessionResponse sessionFor(@NonNull VoiceRoom room, @NonNull UUID userId, boolean onStage);

    RoomSessionResponse sessionFor(@NonNull VoiceRoom room, @NonNull UUID userId, boolean onStage, boolean isModerator);

    /** Whether {@code userId} is currently present in any active voice room. */
    UserLivePresenceResponse getUserPresence(@NonNull UUID userId);

    /** Batch lookup of live-room presence for multiple users. */
    List<UserLivePresenceResponse> getBatchPresence(@NonNull Collection<UUID> userIds);

    /** Idempotent closure used by LiveKit room_finished webhooks, expiry timers, and reconciliation. */
    void closeRoomIfActive(@NonNull UUID roomId);

    /** One-shot host keepalive in response to a solo-room idle warning. */
    void keepalive(@NonNull UUID roomId, @NonNull UUID hostId);

    /** Sends a persistent direct room invitation notification to {@code targetUserId}. */
    void inviteUserToRoom(@NonNull UUID roomId, @NonNull UUID callerId, @NonNull UUID targetUserId);
}
