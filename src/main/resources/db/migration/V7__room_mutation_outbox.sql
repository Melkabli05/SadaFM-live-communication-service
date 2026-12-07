CREATE TABLE room_mutation_outbox (
    id               BIGSERIAL PRIMARY KEY,
    room_id          UUID         NOT NULL REFERENCES voice_rooms (id) ON DELETE CASCADE,
    operation        VARCHAR(16)  NOT NULL CHECK (operation IN ('SETTINGS', 'TRANSFER', 'HANDOVER')),
    former_host_id   UUID,
    target_user_id   UUID,
    previous_max_stage_seats INT,
    attempts         INT          NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    locked_until     TIMESTAMPTZ,
    last_error       VARCHAR(120),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CHECK (
        (operation = 'SETTINGS' AND former_host_id IS NULL AND target_user_id IS NULL AND previous_max_stage_seats IS NOT NULL)
        OR (operation IN ('TRANSFER', 'HANDOVER') AND former_host_id IS NOT NULL AND target_user_id IS NOT NULL AND previous_max_stage_seats IS NULL)
    )
);

CREATE INDEX idx_room_mutation_outbox_pending
    ON room_mutation_outbox (next_attempt_at, id)
    WHERE locked_until IS NULL;

CREATE INDEX idx_room_mutation_outbox_room_order
    ON room_mutation_outbox (room_id, id);
