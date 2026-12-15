local now = tonumber(ARGV[1])
local token = ARGV[2]
local function claim(due, plans, locks, kind)
  local candidates = redis.call('ZRANGEBYSCORE', due, '-inf', now, 'LIMIT', 0, 50)
  for _, workId in ipairs(candidates) do
    local plan = redis.call('HGET', plans, workId)
    if not plan then
      redis.call('ZREM', due, workId)
    else
      local lock = redis.call('HGET', locks, workId)
      local expiresAt = lock and tonumber(string.match(lock, ':(%d+)$')) or 0
      if expiresAt <= now then
        redis.call('HSET', locks, workId, token .. ':' .. (now + 15000))
        redis.call('EXPIRE', locks, 60)
        if kind then return {'CLAIMED', workId, plan, token, kind} end
        return {'CLAIMED', workId, plan, token}
      end
    end
  end
end
-- Mix which queue goes first so one busy category cannot monopolize claims.
-- The old 3-key quiz-only contract and return shape remain unchanged.
local quizOnly = #KEYS < 6
if not quizOnly and (string.byte(token, 1) % 2 == 0) then
  return claim(KEYS[4], KEYS[5], KEYS[6], 'POLL')
    or claim(KEYS[1], KEYS[2], KEYS[3]) or {'NONE'}
end
local quiz = claim(KEYS[1], KEYS[2], KEYS[3])
if quiz then return quiz end
if not quizOnly then
  return claim(KEYS[4], KEYS[5], KEYS[6], 'POLL') or {'NONE'}
end
return {'NONE'}
