local function clear_all_invites(invites_key)
  local prefix = string.gsub(invites_key, 'stage%-invites$', 'stage-invite:')
  local members = redis.call('ZRANGE', invites_key, 0, -1)
  for _, uid in ipairs(members) do
    redis.call('DEL', prefix .. uid)
  end
  redis.call('DEL', invites_key)
end

local function claim_seat(stage, queue, invites, pending, target, maxSeats, now, ttl, seatModes, queueMeta)
  if redis.call('ZSCORE', stage, target) then
    redis.call('HDEL', seatModes, target)
    redis.call('ZREM', queue, target)
    if queueMeta then redis.call('HDEL', queueMeta, target) end
    redis.call('ZREM', invites, target)
    redis.call('DEL', pending)
    return 1
  end

  if redis.call('ZCARD', stage) >= tonumber(maxSeats) then
    clear_all_invites(invites)
    return 0
  end

  redis.call('ZADD', stage, now, target)
  redis.call('HDEL', seatModes, target)
  redis.call('ZREM', queue, target)
  if queueMeta then redis.call('HDEL', queueMeta, target) end
  redis.call('ZREM', invites, target)
  redis.call('DEL', pending)
  redis.call('EXPIRE', stage, ttl)

  if redis.call('ZCARD', stage) >= tonumber(maxSeats) then
    clear_all_invites(invites)
  end

  return 2
end
