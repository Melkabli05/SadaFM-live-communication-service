-- KEYS[1] = hand-raise queue zset, KEYS[2] = stage-invites zset, KEYS[3] = stage-invite TTL key,
-- KEYS[4] = queue meta hash
-- ARGV[1] = userId
-- Clear a user's queued hand (and its intent/mode meta) and pending invitation
-- as one Redis operation.
local queued = redis.call('ZREM', KEYS[1], ARGV[1])
local meta = KEYS[4] and redis.call('HDEL', KEYS[4], ARGV[1]) or 0
local invited = redis.call('ZREM', KEYS[2], ARGV[1])
local invite = redis.call('DEL', KEYS[3])
return (queued > 0 or meta > 0 or invited > 0 or invite > 0) and 1 or 0
