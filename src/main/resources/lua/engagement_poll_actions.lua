local pollKey = KEYS[7]
local progressEvents = {}
if action == 'open' and user ~= host then return {'HOST_ONLY'} end
if action ~= 'vote' and not moderator then return {'FORBIDDEN'} end
-- Public view of a poll: the only shape that ever leaves the server (HTTP
-- response and SSE broadcast share it). Keep in sync with the copy in
-- engagement_snapshot.lua.
--   * anonymous (default, incl. polls opened before the flag existed):
--     voter ids are never included.
--   * named mode: votersA/votersB list who picked each option.
--   * hideResultsUntilClose while OPEN: counts are masked to zero,
--     resultsHidden is set and voter lists are withheld (their length and
--     contents would reveal the split). Closing reveals everything.
local function publicPoll(poll)
  local view = {
    id=poll.id, question=poll.question, optionA=poll.optionA, optionB=poll.optionB,
    status=poll.status,
    anonymous=poll.anonymous ~= false,
    hideResultsUntilClose=poll.hideResultsUntilClose == true,
    endsAt=poll.endsAt,
  }
  view.resultsHidden = view.hideResultsUntilClose and poll.status ~= 'CLOSED'
  if view.resultsHidden then
    view.countA = 0
    view.countB = 0
  else
    view.countA = tonumber(redis.call('HGET', pollKey, 'countA')) or 0
    view.countB = tonumber(redis.call('HGET', pollKey, 'countB')) or 0
    if not view.anonymous then
      local votersA, votersB = {}, {}
      local fields = redis.call('HGETALL', pollKey)
      for index = 1, #fields, 2 do
        local voter = string.match(fields[index], '^v:(.+)$')
        if voter then
          if fields[index + 1] == 'A' then table.insert(votersA, voter)
          elseif fields[index + 1] == 'B' then table.insert(votersB, voter) end
        end
      end
      table.sort(votersA)
      table.sort(votersB)
      -- Omit empty lists: cjson encodes an empty table as {} rather than [].
      if #votersA > 0 then view.votersA = votersA end
      if #votersB > 0 then view.votersB = votersB end
    end
  end
  return view
end
local poll
if action == 'open' then
  poll = {id=data.id, question=data.question, optionA=data.optionA, optionB=data.optionB, status='OPEN', countA=0, countB=0,
    anonymous=data.anonymous ~= false, hideResultsUntilClose=data.hideResultsUntilClose == true,
    endsAt=optional(data.endsAt)}
  redis.call('DEL', pollKey)
  redis.call('HSET', pollKey, 'meta', cjson.encode(poll), 'countA', 0, 'countB', 0)
  redis.call('EXPIRE', pollKey, ttl)
else
  local meta = redis.call('HGET', pollKey, 'meta')
  if not meta then return {'ROUND_CHANGED'} end
  poll = cjson.decode(meta)
  if optional(data.id) and data.id ~= poll.id then return {'ROUND_CHANGED'} end
  -- Scheduled close must not touch a replacement poll or a changed deadline.
  if action == 'timer' then
    if not poll.endsAt or poll.endsAt ~= optional(data.deadline) then return {'ROUND_CHANGED'} end
    if now < poll.endsAt then return {'NOT_DUE'} end
  end
  -- Snapshots and votes retain the deadline fallback if a timer is delayed.
  if poll.status == 'OPEN' and poll.endsAt and now >= poll.endsAt then
    poll.status = 'CLOSED'
    redis.call('HSET', pollKey, 'meta', cjson.encode(poll))
  end
  if action == 'close' or action == 'timer' then
    -- Idempotent: closing an already-closed (or deadline-closed) poll
    -- returns the final results instead of ROUND_CHANGED, so the moderator
    -- autopilot racing the deadline does not surface an error.
    if poll.status ~= 'CLOSED' then
      poll.status = 'CLOSED'
      redis.call('HSET', pollKey, 'meta', cjson.encode(poll))
    end
  elseif poll.status ~= 'OPEN' then
    -- Vote after close/deadline: not counted, but return the closed poll so
    -- the voter (and, via broadcast, the room) sees the final results.
    queueProgressEvents(progressEvents)
    return {'OK', cjson.encode({revision=revision(), serverNow=now, poll=publicPoll(poll),
      gamification=roomGamification(), progressEvents=pendingProgressEvents()})}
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
queueProgressEvents(progressEvents)
return {'OK', cjson.encode({revision=revision(), serverNow=now, poll=publicPoll(poll),
  gamification=roomGamification(), progressEvents=pendingProgressEvents()})}
