package com.sadafm.livecommunication.domain.event;

import java.util.UUID;

public record StageInviteExpired(UUID roomId, UUID userId) {
}