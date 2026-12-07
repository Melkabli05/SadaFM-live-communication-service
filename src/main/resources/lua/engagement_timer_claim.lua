local candidates = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', tonumber(ARGV[1]), 'LIMIT', 0, 50)
for _, roomId in ipairs(candidates) do
  local plan = redis.call('HGET', KEYS[2], roomId)
  if not plan then
    redis.call('ZREM', KEYS[1], roomId)
  else
    local lock = redis.call('HGET', KEYS[3], roomId)
    local expiresAt = lock and tonumber(string.match(lock, ':(%d+)$')) or 0
    if expiresAt <= tonumber(ARGV[1]) then
      local token = ARGV[2]
      redis.call('HSET', KEYS[3], roomId, token .. ':' .. (tonumber(ARGV[1]) + 15000))
      redis.call('EXPIRE', KEYS[3], 60)
      return {'CLAIMED', roomId, plan, token}
    end
  end
end
return {'NONE'}
