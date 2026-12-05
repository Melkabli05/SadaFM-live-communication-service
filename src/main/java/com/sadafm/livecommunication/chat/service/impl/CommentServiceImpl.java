package com.sadafm.livecommunication.chat.service.impl;

import com.sadafm.livecommunication.chat.domain.ChatEvent;
import com.sadafm.livecommunication.chat.domain.ChatState;
import com.sadafm.livecommunication.chat.domain.CommentMention;
import com.sadafm.livecommunication.chat.domain.CommentType;
import com.sadafm.livecommunication.chat.domain.Reaction;
import com.sadafm.livecommunication.chat.domain.RoomComment;
import com.sadafm.livecommunication.chat.repository.CommentRepository;
import com.sadafm.livecommunication.chat.service.CommentService;
import com.sadafm.livecommunication.media.integration.LiveKitGateway;
import com.sadafm.livecommunication.notification.service.RoomNotificationService;
import com.sadafm.livecommunication.participant.domain.ParticipantPreview;
import com.sadafm.livecommunication.presence.repository.PresenceRepository;
import com.sadafm.livecommunication.room.domain.RoomSpeakerSummary;
import com.sadafm.livecommunication.room.domain.VoiceRoom;
import com.sadafm.livecommunication.room.repository.SpeakerProfileRepository;
import com.sadafm.livecommunication.room.service.RoomAccessValidator;
import com.sadafm.livecommunication.room.service.EngagementService;
import com.sadafm.livecommunication.room.service.VoiceRoomService;
import com.sadafm.livecommunication.shared.config.ProblemType;
import com.sadafm.livecommunication.shared.util.TextSanitizer;
import com.sadafm.livecommunication.stage.repository.StageRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.zalando.problem.ThrowableProblem;

import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Singleton
@Slf4j
@RequiredArgsConstructor
class CommentServiceImpl implements CommentService {

    private static final int MAX_MENTIONS_PER_COMMENT = 10;

    private static final Pattern BLOCKED_IMAGE_PATTERN = Pattern.compile(
            "(?is)(data:image/|<img\\b|!\\[[^\\]]*\\]\\([^)]+\\)|https?://\\S+\\.(?:png|jpe?g|webp|gif|svg|bmp|avif)(?:[?#]\\S*)?)");
    private static final Pattern STORY_LINE_PATTERN = Pattern.compile("^\\s*Story:\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_GUESS_PATTERN = Pattern.compile("^\\s*Guess:\\s*(.+)$", Pattern.CASE_INSENSITIVE);

    // GIFs come from KLIPY only (the frontend searches KLIPY directly); any other
    // host — including the old Tenor/Giphy CDNs — is rejected with 400.
    private static final Set<String> ALLOWED_GIF_HOSTS = Set.of("static.klipy.com");

    private final VoiceRoomService rooms;
    private final EngagementService engagement;
    private final CommentRepository comments;
    private final RoomAccessValidator access;
    private final StageRepository stage;
    private final PresenceRepository presence;
    private final SpeakerProfileRepository speakerProfiles;
    private final RoomNotificationService notifications;
    private final LiveKitGateway gateway;
    private final ReactionThrottle throttle;
    private final Clock clock;

    @Override
    public ChatState chat(UUID roomId, UUID userId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        boolean canModerate = room.isHost(userId) || stage.isModerator(roomId, userId);
        return comments.state(roomId, userId, canModerate).orElseThrow(() -> notInRoom(roomId, userId));
    }

    @Override
    public RoomComment post(UUID roomId, UUID userId, CommentType type, String content, @Nullable String correctedContent,
                            @Nullable UUID replyTo, @Nullable String tip, @Nullable List<CommentMention> mentions,
                            @Nullable Integer width, @Nullable Integer height) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        String said = TextSanitizer.cleanMultiLine(content);
        String corrected = correctedContent == null ? null : TextSanitizer.cleanMultiLine(correctedContent);
        if (corrected != null && !TextSanitizer.isVisible(corrected)) {
            corrected = null;
        }
        String cleanedTip = tip == null ? null : TextSanitizer.cleanSingleLine(tip);
        if (cleanedTip != null && !TextSanitizer.isVisible(cleanedTip)) {
            cleanedTip = null;
        }
        if (!TextSanitizer.isVisible(said)) {
            throw ProblemType.INVALID_COMMENT.because("A comment cannot be empty");
        }
        if (type == CommentType.CORRECTION && corrected == null) {
            throw ProblemType.INVALID_COMMENT.because("A correction needs the corrected phrase");
        }
        if (type != CommentType.CORRECTION && (corrected != null || cleanedTip != null)) {
            throw ProblemType.INVALID_COMMENT.because("Only a correction has a corrected phrase");
        }
        if (type == CommentType.GIF) {
            if (!isValidGifUrl(said)) {
                throw ProblemType.INVALID_COMMENT.because("Only approved GIF links are allowed");
            }
        } else if (containsImagePayload(said) || containsImagePayload(corrected) || containsImagePayload(cleanedTip)) {
            throw ProblemType.INVALID_COMMENT.because("Images are not supported in comments");
        }

        if ((width != null && width < 1) || (height != null && height < 1)) {
            throw ProblemType.INVALID_COMMENT.because("GIF dimensions must be positive");
        }

        List<CommentMention> validatedMentions = sanitizeMentions(type, said, mentions);

        RoomComment comment = new RoomComment(UUID.randomUUID(), userId, type, said, corrected, replyTo,
                clock.instant(), null, cleanedTip, validatedMentions, width, height);
        switch (comments.post(roomId, userId, comment)) {
            case NOT_IN_ROOM -> throw notInRoom(roomId, userId);
            case MUTED -> throw ProblemType.CHAT_MUTED.because("The host has muted you in this room's chat");
            case TOO_FAST -> throw ProblemType.COMMENTING_TOO_FAST.because("Wait a moment before commenting again");
            case KEPT -> {
                gateway.broadcastChatEvent(ChatEvent.posted(roomId, comment.createdAt(), comment));
                recordEngagementContribution(roomId, userId, type, said);
                dispatchOfflineChatNotifications(room, userId, type == CommentType.GIF ? "Sent a GIF" : said, replyTo, validatedMentions);
            }
        }
        return comment;
    }

    private void recordEngagementContribution(UUID roomId, UUID userId, CommentType type, String content) {
        if (type != CommentType.TEXT) return;
        var storyLine = STORY_LINE_PATTERN.matcher(content);
        var wordGuess = WORD_GUESS_PATTERN.matcher(content);
        try {
            if (storyLine.matches()) {
                engagement.recordStoryLine(roomId, userId, storyLine.group(1));
            } else if (wordGuess.matches()) {
                engagement.recordWordGuess(roomId, userId, wordGuess.group(1));
            }
        } catch (RuntimeException e) {
            log.warn("Could not record engagement contribution in room {}", roomId, e);
        }
    }

    private void dispatchOfflineChatNotifications(
            VoiceRoom room,
            UUID authorId,
            String previewText,
            @Nullable UUID replyTo,
            @Nullable List<CommentMention> validatedMentions) {
        List<UUID> mentionedIds = validatedMentions == null
                ? List.of()
                : validatedMentions.stream()
                        .map(CommentMention::userId)
                        .filter(id -> id != null && !id.equals(authorId))
                        .distinct()
                        .toList();
        if (mentionedIds.isEmpty() && replyTo == null) {
            return;
        }

        try {
            UUID replyAuthor = replyTo == null
                    ? null
                    : comments.authorOf(room.id(), replyTo)
                            .filter(author -> !author.equals(authorId) && !mentionedIds.contains(author))
                            .orElse(null);

            List<UUID> offlineMentions = mentionedIds.stream()
                    .filter(id -> !presence.isPresent(room.id(), id))
                    .toList();
            boolean replyTargetOffline = replyAuthor != null && !presence.isPresent(room.id(), replyAuthor);

            if (offlineMentions.isEmpty() && !replyTargetOffline) {
                return;
            }

            RoomSpeakerSummary summary = speakerProfiles.findSummaries(List.of(authorId)).get(authorId);
            ParticipantPreview preview = summary == null
                    ? null
                    : new ParticipantPreview(summary.id(), summary.displayName(), summary.avatarUrl(), summary.nativeLanguage(), false);

            if (!offlineMentions.isEmpty()) {
                notifications.notifyCommentMentions(authorId, room.id(), room.title(), previewText, offlineMentions, preview);
            }
            if (replyTargetOffline) {
                notifications.notifyCommentReply(authorId, replyAuthor, room.id(), room.title(), previewText, preview);
            }
        } catch (RuntimeException e) {
            log.warn("Failed to evaluate offline chat notifications in room {}", room.id(), e);
        }
    }

    @Override
    public void react(UUID roomId, UUID userId, UUID commentId, Reaction reaction) {
        change(roomId, userId, commentId, reaction);
    }

    @Override
    public void unreact(UUID roomId, UUID userId, UUID commentId) {
        change(roomId, userId, commentId, null);
    }

    private void change(UUID roomId, UUID userId, UUID commentId, @Nullable Reaction reaction) {
        rooms.getRequiredActiveRoom(roomId);
        if (!throttle.allow(roomId, userId)) {
            throw ProblemType.REACTING_TOO_FAST.because("Wait a moment before reacting again");
        }
        CommentRepository.Reacted reacted = comments.react(roomId, userId, commentId, reaction);
        switch (reacted.outcome()) {
            case NOT_IN_ROOM -> throw notInRoom(roomId, userId);
            case MUTED -> throw ProblemType.CHAT_MUTED.because("The host has muted you in this room's chat");
            case NO_SUCH_COMMENT -> throw ProblemType.COMMENT_NOT_FOUND.because("Comment " + commentId + " is not in this room's chat");
            case UNCHANGED -> { }
            case CHANGED -> gateway.broadcastChatEvent(ChatEvent.reacted(roomId, clock.instant(), commentId, userId, reaction, reacted.previous()));
        }
    }

    @Override
    public void delete(UUID roomId, UUID hostId, UUID commentId) {
        VoiceRoom room = requireModeratorOrHost(roomId, hostId, "delete comments");
        if (!room.isHost(hostId)) {
            comments.authorOf(roomId, commentId)
                    .filter(room::isHost)
                    .ifPresent(author -> {
                        throw ProblemType.NOT_ROOM_HOST.because("Moderators cannot delete the host's comments");
                    });
        }
        if (comments.delete(roomId, commentId)) {
            gateway.broadcastChatEvent(ChatEvent.deleted(roomId, clock.instant(), commentId));
        }
    }

    @Override
    public void mute(UUID roomId, UUID hostId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        if (room.isHost(targetUserId)) {
            access.requireHost(room, hostId, "mute people in the chat");
            throw ProblemType.CANNOT_MUTE_HOST.because("The host cannot be muted in their own chat");
        }
        access.requireCanModerateTarget(room, hostId, targetUserId, "mute people in the chat");
        comments.mute(roomId, targetUserId);
        gateway.broadcastChatEvent(ChatEvent.muted(roomId, clock.instant(), targetUserId));
    }

    @Override
    public void unmute(UUID roomId, UUID hostId, UUID targetUserId) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireCanModerateTarget(room, hostId, targetUserId, "unmute people in the chat");
        comments.unmute(roomId, targetUserId);
        gateway.broadcastChatEvent(ChatEvent.unmuted(roomId, clock.instant(), targetUserId));
    }

    @Override
    public void pinTopic(UUID roomId, UUID hostId, String topic) {
        requireModeratorOrHost(roomId, hostId, "pin a topic");
        String pinned = TextSanitizer.cleanMultiLine(topic);
        if (!TextSanitizer.isVisible(pinned)) {
            throw ProblemType.INVALID_COMMENT.because("A topic cannot be empty");
        }
        comments.pinTopic(roomId, pinned);
        gateway.broadcastChatEvent(ChatEvent.topic(roomId, clock.instant(), pinned));
    }

    @Override
    public void clearTopic(UUID roomId, UUID hostId) {
        requireModeratorOrHost(roomId, hostId, "clear the topic");
        comments.clearTopic(roomId);
        gateway.broadcastChatEvent(ChatEvent.topic(roomId, clock.instant(), null));
    }

    @Override
    public void pinComment(UUID roomId, UUID hostId, UUID commentId) {
        requireModeratorOrHost(roomId, hostId, "pin comments");
        if (comments.pinComment(roomId, commentId)) {
            gateway.broadcastChatEvent(ChatEvent.pinned(roomId, clock.instant(), commentId));
        } else {
            throw ProblemType.COMMENT_NOT_FOUND.because("Comment " + commentId + " is not in this room's chat");
        }
    }

    @Override
    public void unpinComment(UUID roomId, UUID hostId, UUID commentId) {
        requireModeratorOrHost(roomId, hostId, "unpin comments");
        if (comments.unpinComment(roomId, commentId)) {
            gateway.broadcastChatEvent(ChatEvent.unpinned(roomId, clock.instant(), commentId));
        } else {
            throw ProblemType.COMMENT_NOT_FOUND.because("Comment " + commentId + " is not in this room's chat");
        }
    }

    private static @Nullable List<CommentMention> sanitizeMentions(CommentType type,
                                                                   String said,
                                                                   @Nullable List<CommentMention> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        if (type != CommentType.TEXT) {
            throw ProblemType.INVALID_COMMENT.because("Mentions are only supported on text comments");
        }
        if (raw.size() > MAX_MENTIONS_PER_COMMENT) {
            throw ProblemType.INVALID_COMMENT.because("A comment can contain at most " + MAX_MENTIONS_PER_COMMENT + " mentions");
        }
        List<CommentMention> sorted = raw.stream()
                .sorted(Comparator.comparingInt(CommentMention::offset))
                .toList();
        List<CommentMention> cleaned = new ArrayList<>(sorted.size());
        int lastEnd = 0;
        for (CommentMention mention : sorted) {
            if (mention == null || mention.userId() == null) {
                continue;
            }
            int offset = mention.offset();
            int length = mention.length();
            if (offset < lastEnd || length < 2 || offset + length > said.length() || said.charAt(offset) != '@') {
                continue;
            }
            String cleanUsername = mention.username() == null ? null : TextSanitizer.cleanSingleLine(mention.username());
            if (cleanUsername != null && cleanUsername.isEmpty()) {
                cleanUsername = null;
            }
            String cleanDisplayName = mention.displayName() == null ? null : TextSanitizer.cleanSingleLine(mention.displayName());
            if (cleanDisplayName != null && cleanDisplayName.isEmpty()) {
                cleanDisplayName = null;
            }
            cleaned.add(new CommentMention(mention.userId(), offset, length, cleanUsername, cleanDisplayName));
            lastEnd = offset + length;
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static ThrowableProblem notInRoom(UUID roomId, UUID userId) {
        return ProblemType.NOT_IN_ROOM.because(userId + " has not joined room " + roomId);
    }

    private VoiceRoom requireModeratorOrHost(UUID roomId, UUID requesterId, String action) {
        VoiceRoom room = rooms.getRequiredActiveRoom(roomId);
        access.requireModeratorOrHost(room, requesterId, action);
        return room;
    }

    private static boolean containsImagePayload(@Nullable String text) {
        return text != null && BLOCKED_IMAGE_PATTERN.matcher(text).find();
    }

    private static boolean isValidGifUrl(String url) {
        try {
            URI uri = URI.create(url.strip());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return false;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return ALLOWED_GIF_HOSTS.contains(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
