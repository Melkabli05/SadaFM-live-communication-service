-- Shared by the atomic mutation and the batched read. Never copy private activity or poll data.
local function directoryEngagement(metaKey, activityKey, pollKey, now, revision)
  local summary = {revision=revision or tonumber(redis.call('HGET', metaKey, 'directoryRevision') or '0'), pollOpen=false}
  local activityJson = redis.call('GET', activityKey)
  if activityJson then
    local activity = cjson.decode(activityJson)
    if activity.status ~= 'COMPLETED' then summary.activity = activity.type end
  end

  local pollJson = redis.call('HGET', pollKey, 'meta')
  if pollJson then
    local poll = cjson.decode(pollJson)
    local deadline = tonumber(poll.endsAt)
    if poll.status == 'OPEN' and (not deadline or deadline > now) then
      summary.pollOpen = true
      summary.pollEndsAt = deadline
    end
  end
  return summary
end

local function publishDirectoryEngagement(metaKey, activityKey, pollKey, now, roomId, channel)
  local summary = directoryEngagement(metaKey, activityKey, pollKey, now, 0)
  local marker = (summary.activity or '') .. ':' .. tostring(summary.pollOpen) .. ':' .. tostring(summary.pollEndsAt or '')
  local previous = redis.call('HGET', metaKey, 'directoryStatus')
  if marker ~= previous then
    -- An observer cannot use gaps in the directory sequence to count private actions.
    summary.revision = redis.call('HINCRBY', metaKey, 'directoryRevision', 1)
    local sent = redis.pcall('PUBLISH', channel, cjson.encode({
      type='ROOM_ENGAGEMENT', roomId=roomId, engagement=summary,
    }))
    -- The live game must succeed even if the optional directory broadcast fails.
    if not (type(sent) == 'table' and sent.err) then
      redis.call('HSET', metaKey, 'directoryStatus', marker)
    end
  end
end
