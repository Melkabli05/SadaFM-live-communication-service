-- KEYS[1] = stage zset, KEYS[2] = hand-raise queue zset, KEYS[3] = stage-invites zset, KEYS[4] = stage-invite TTL key
-- ARGV[1] = userId, ARGV[2] = max seats, ARGV[3] = now (epoch millis), ARGV[4] = key ttl seconds
-- Seats the user atomically, takes them off the hand-raise queue, and clears invites if the stage becomes full.
-- Returns: 0 = stage full, 1 = was already on stage, 2 = seated

local function clear_all_invites(invites_key)
  local prefix = string.gsub(invites_key, 'stage%-invites$', 'stage-invite:')
  local members = redis.call('ZRANGE', invites_key, 0, -1)
  for _, uid in ipairs(members) do
    redis.call('DEL', prefix .. uid)
  end
  redis.call('DEL', invites_key)
end

if redis.call('ZSCORE', KEYS[1], ARGV[1]) then
  redis.call('ZREM', KEYS[2], ARGV[1])
  redis.call('ZREM', KEYS[3], ARGV[1])
  redis.call('DEL', KEYS[4])
  return 1
end

if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then
  clear_all_invites(KEYS[3])
  return 0
end

redis.call('ZADD', KEYS[1], ARGV[3], ARGV[1])
redis.call('ZREM', KEYS[2], ARGV[1])
redis.call('ZREM', KEYS[3], ARGV[1])
redis.call('DEL', KEYS[4])
redis.call('EXPIRE', KEYS[1], ARGV[4])

if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then
  clear_all_invites(KEYS[3])
end

return 2