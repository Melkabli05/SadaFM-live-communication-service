ALTER TABLE room_mutation_outbox
    ADD COLUMN host_exit_abrupt BOOLEAN,
    ADD COLUMN target_was_on_stage BOOLEAN,
    ADD COLUMN target_seat_joined_at_millis BIGINT;

ALTER TABLE room_mutation_outbox
    DROP CONSTRAINT room_mutation_outbox_operation_check,
    ADD CONSTRAINT room_mutation_outbox_operation_check
        CHECK (operation IN ('SETTINGS', 'TRANSFER', 'HANDOVER', 'HOST_EXIT'));

ALTER TABLE room_mutation_outbox
    DROP CONSTRAINT room_mutation_outbox_check,
    ADD CONSTRAINT room_mutation_outbox_check
        CHECK (
            (operation = 'SETTINGS' AND former_host_id IS NULL AND target_user_id IS NULL
                AND previous_max_stage_seats IS NOT NULL AND host_exit_abrupt IS NULL AND target_was_on_stage IS NULL
                AND target_seat_joined_at_millis IS NULL)
            OR (operation IN ('TRANSFER', 'HANDOVER') AND former_host_id IS NOT NULL AND target_user_id IS NOT NULL
                AND previous_max_stage_seats IS NULL AND host_exit_abrupt IS NULL AND target_was_on_stage IS NULL
                AND target_seat_joined_at_millis IS NULL)
            OR (operation = 'HOST_EXIT' AND former_host_id IS NOT NULL AND target_user_id IS NOT NULL
                AND previous_max_stage_seats IS NULL AND host_exit_abrupt IS NOT NULL AND target_was_on_stage IS NOT NULL
                AND target_seat_joined_at_millis IS NOT NULL)
        );
