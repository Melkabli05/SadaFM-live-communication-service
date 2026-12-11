-- KEYS[1] = stage zset, KEYS[2] = hand-raise queue zset, KEYS[3] = queue meta hash,
-- KEYS[4] = moderators set
--   meta field = userId, value = "MODE|INTENT|SHARE" (INTENT may be empty, SHARE 0/1)
-- ARGV[1] = userId, ARGV[2] = now (epoch millis, queue order), ARGV[3] = key ttl seconds
-- ARGV[4] = requested mode (STANDARD|MICRO_MIC), ARGV[5] = intent ('' if none), ARGV[6] = shareIntent (0|1)
-- Returns: -2 if moderator, -1 if already on stage, 0 if already queued with
-- the same meta, otherwise the 1-based queue position. Re-joining while queued
-- updates intent/mode/share but keeps the original position; a changed meta
-- returns the position so the caller re-broadcasts the queue.
if KEYS[4] and redis.call('SISMEMBER', KEYS[4], ARGV[1]) == 1 then
  return -2
end
if redis.call('ZSCORE', KEYS[1], ARGV[1]) then
  return -1
end
local meta = ARGV[4] .. '|' .. ARGV[5] .. '|' .. ARGV[6]
local existing = redis.call('HGET', KEYS[3], ARGV[1])
local added = redis.call('ZADD', KEYS[2], 'NX', ARGV[2], ARGV[1])
redis.call('HSET', KEYS[3], ARGV[1], meta)
redis.call('EXPIRE', KEYS[2], ARGV[3])
redis.call('EXPIRE', KEYS[3], ARGV[3])
if added == 0 and existing == meta then
  return 0
end
return redis.call('ZRANK', KEYS[2], ARGV[1]) + 1
