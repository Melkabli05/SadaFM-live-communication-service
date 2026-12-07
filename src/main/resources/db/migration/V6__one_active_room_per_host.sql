DO $$
BEGIN
    IF EXISTS (
        SELECT host_id
        FROM voice_rooms
        WHERE status = 'ACTIVE'
        GROUP BY host_id
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'Cannot enforce one active room per host until duplicate active rooms are reconciled';
    END IF;
END;
$$;

CREATE UNIQUE INDEX idx_voice_rooms_one_active_per_host
    ON voice_rooms (host_id)
    WHERE status = 'ACTIVE';

DROP INDEX idx_voice_rooms_active_host;
