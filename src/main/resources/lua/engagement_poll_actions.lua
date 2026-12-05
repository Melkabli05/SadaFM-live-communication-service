local pollKey = KEYS[7]
local progressEvents = {}
if action ~= 'vote' and not moderator then return {'FORBIDDEN'} end
local poll
if action == 'open' then
  poll = {id=data.id, question=data.question, optionA=data.optionA, optionB=data.optionB, status='OPEN', countA=0, countB=0}
  redis.call('DEL', pollKey)
  redis.call('HSET', pollKey, 'meta', cjson.encode(poll), 'countA', 0, 'countB', 0)
  redis.call('EXPIRE', pollKey, ttl)
else
  local meta = redis.call('HGET', pollKey, 'meta')
  if not meta then return {'ROUND_CHANGED'} end
  poll = cjson.decode(meta)
  if poll.status ~= 'OPEN' or (optional(data.id) and data.id ~= poll.id) then return {'ROUND_CHANGED'} end
  if action == 'close' then
    poll.status = 'CLOSED'
    redis.call('HSET', pollKey, 'meta', cjson.encode(poll))
  else
    if not present(user) then return {'NOT_IN_ROOM'} end
    local rateA = tonumber(redis.call('HGET', pollKey, 'rateA:' .. user) or 0)
    local rateB = tonumber(redis.call('HGET', pollKey, 'rateB:' .. user) or 0)
    if now - rateA < 3000 and now - rateB < 3000 then return {'POLL_TOO_FAST'} end
    if rateA < rateB then rateA = now else rateB = now end
    redis.call('HSET', pollKey, 'rateA:' .. user, rateA, 'rateB:' .. user, rateB)
    local previous = redis.call('HGET', pollKey, 'v:' .. user)
    if previous ~= data.choice then
      if previous then redis.call('HINCRBY', pollKey, 'count' .. previous, -1) end
      redis.call('HINCRBY', pollKey, 'count' .. data.choice, 1)
      redis.call('HSET', pollKey, 'v:' .. user, data.choice)
      if not previous then
        local stats = player(user)
        stats.points = stats.points + 10
        stats.pollsVotedCount = stats.pollsVotedCount + 1
        savePlayer(stats)
        table.insert(progressEvents, {
          eventId=poll.id .. ':' .. user, userId=user, activityId=poll.id,
          kind='POLL_VOTE', correct=true, points=10, createdAt=now
        })
      end
    end
  end
end
poll.countA = tonumber(redis.call('HGET', pollKey, 'countA'))
poll.countB = tonumber(redis.call('HGET', pollKey, 'countB'))
queueProgressEvents(progressEvents)
return {'OK', cjson.encode({revision=revision(), serverNow=now, poll=poll,
  gamification=roomGamification(), progressEvents=pendingProgressEvents()})}
