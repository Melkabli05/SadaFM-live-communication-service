-- KEYS[1] = stage zset, KEYS[2] = stage-invites zset, KEYS[3] = stage-invite TTL key
-- ARGV[1] = userId, ARGV[2] = max seats, ARGV[3] = now (epoch millis), ARGV[4] = expiresAt (epoch millis),
-- ARGV[5] = invite ttl seconds, ARGV[6] = state ttl seconds, ARGV[7] = inviteMeta ("inviteId|inviterId")
-- Atomically creates a stage invite when seats remain and the user is not on stage or already invited.
-- Returns: -2 = already invited, -1 = already on stage, 0 = stage full, 1 = invited

local function clear_all_invites(invites_key)
  local prefix = string.gsub(invites_key, 'stage%-invites$', 'stage-invite:')
  local members = redis.call('ZRANGE', invites_key, 0, -1)
  for _, uid in ipairs(members) do
    redis.call('DEL', prefix .. uid)
  end
  redis.call('DEL', invites_key)
end

redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', tonumber(ARGV[3]) - 1)

if redis.call('ZSCORE', KEYS[1], ARGV[1]) then
  return -1
end

if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then
  clear_all_invites(KEYS[2])
  return 0
end

if redis.call('ZSCORE', KEYS[2], ARGV[1]) and redis.call('EXISTS', KEYS[3]) == 1 then
  return -2
end

redis.call('ZADD', KEYS[2], ARGV[4], ARGV[1])
redis.call('EXPIRE', KEYS[2], ARGV[6])
redis.call('SET', KEYS[3], ARGV[7], 'EX', ARGV[5])
return 1