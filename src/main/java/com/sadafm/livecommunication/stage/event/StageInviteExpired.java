package com.sadafm.livecommunication.stage.event;

import java.util.UUID;

public record StageInviteExpired(UUID roomId, UUID userId) {
}