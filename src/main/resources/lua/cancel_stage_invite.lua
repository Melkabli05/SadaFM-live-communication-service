-- KEYS[1] = stage-invites zset, KEYS[2] = stage-invite TTL key
-- ARGV[1] = userId
-- Remove the invite index and metadata together so acceptance cannot race cancellation.
local removed = redis.call('ZREM', KEYS[1], ARGV[1])
local deleted = redis.call('DEL', KEYS[2])
return (removed > 0 or deleted > 0) and 1 or 0
