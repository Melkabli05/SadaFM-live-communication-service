-- KEYS[1] = stage zset, KEYS[2] = hand-raise queue zset, KEYS[3] = queue meta hash,
-- KEYS[4] = seat modes hash
-- ARGV[1] = leaving userId, ARGV[2] = now (epoch millis), ARGV[3] = key ttl seconds
-- Frees the seat and atomically seats the longest-waiting queued user, honouring
-- their requested mode. Returns false if no seat was freed or nobody waited,
-- otherwise { promotedUserId, requestedMode, intent, shareIntent }.
-- Caller must apply MICRO_MIC soft expiry when requestedMode == 'MICRO_MIC'.
if redis.call('ZREM', KEYS[1], ARGV[1]) == 0 then
  return false
end
if KEYS[4] then redis.call('HDEL', KEYS[4], ARGV[1]) end
local head = redis.call('ZRANGE', KEYS[2], 0, 0)
if #head == 0 then
  return false
end
local promoted = head[1]
local meta = redis.call('HGET', KEYS[3], promoted) or 'STANDARD||0'
redis.call('ZREM', KEYS[2], promoted)
redis.call('HDEL', KEYS[3], promoted)
if KEYS[4] then redis.call('HDEL', KEYS[4], promoted) end
redis.call('ZADD', KEYS[1], ARGV[2], promoted)
redis.call('EXPIRE', KEYS[1], ARGV[3])
local mode, intent, share = string.match(meta, '^([^|]*)|([^|]*)|([^|]*)$')
return { promoted, mode or 'STANDARD', intent or '', share or '0' }
