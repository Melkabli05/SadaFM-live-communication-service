local events = cjson.decode(ARGV[1])
local stats = KEYS[1]
local days = KEYS[2]
local seen = KEYS[3]
local eventTtl = 31536000
local dayMillis = 86400000

local function numberField(field)
  return tonumber(redis.call('HGET', stats, field) or 0)
end

local function addNumber(field, amount)
  if amount ~= 0 then redis.call('HINCRBY', stats, field, amount) end
end

local function addActiveDay(createdAt)
  local day = math.floor(tonumber(createdAt) / dayMillis)
  if redis.call('ZADD', days, 'NX', day, tostring(day)) == 1 then
    addNumber('activeDaysCount', 1)
  end
  local totalDays = redis.call('ZCARD', days)
  if totalDays > 366 then redis.call('ZREMRANGEBYRANK', days, 0, totalDays - 367) end
  local activeDays = redis.call('ZREVRANGE', days, 0, 365, 'WITHSCORES')
  local streak = 0
  local longest = 0
  local previous = nil
  local currentRun = 0
  local today = math.floor(tonumber(ARGV[2]) / dayMillis)
  for index = 2, #activeDays, 2 do
    local dayNumber = tonumber(activeDays[index])
    if previous and previous - dayNumber == 1 then
      currentRun = currentRun + 1
    else
      currentRun = 1
    end
    if currentRun > longest then longest = currentRun end
    previous = dayNumber
  end
  local latest = #activeDays > 0 and tonumber(activeDays[2]) or nil
  if latest and (latest == today or latest == today - 1) then
    streak = currentRun
  end
  redis.call('HSET', stats, 'currentDayStreak', streak,
      'longestDayStreak', math.max(numberField('longestDayStreak'), longest),
      'lastActiveDay', latest or '')
end

for _, event in ipairs(events) do
  local eventId = tostring(event.eventId or '')
  local userId = tostring(event.userId or '')
  local kind = tostring(event.kind or '')
  if eventId ~= '' and userId ~= '' and kind ~= '' and redis.call('SADD', seen, eventId) == 1 then
    local activityId = tostring(event.activityId or '')
    local points = math.max(0, tonumber(event.points) or 0)
    local createdAt = tonumber(event.createdAt) or tonumber(ARGV[2])
    addNumber('totalPoints', points)
    if activityId ~= '' and redis.call('SADD', seen, 'activity:' .. activityId) == 1 then
      addNumber('activitiesParticipatedCount', 1)
    end
    addActiveDay(createdAt)
    if kind == 'WORD_SOLVE' then
      addNumber('wordSolvesCount', 1)
      addNumber('wordPointsTotal', points)
      local streak = numberField('wordCurrentStreak') + 1
      redis.call('HSET', stats, 'wordCurrentStreak', streak,
          'wordBestStreak', math.max(numberField('wordBestStreak'), streak))
      if tonumber(event.rank) == 1 then addNumber('wordFirstSolvesCount', 1) end
      local elapsed = tonumber(event.elapsedSeconds)
      if elapsed and elapsed > 0 then
        local fastest = tonumber(redis.call('HGET', stats, 'wordFastestSolveSec') or '')
        redis.call('HSET', stats, 'wordFastestSolveSec', fastest and math.min(fastest, elapsed) or elapsed)
      end
    elseif kind == 'WORD_MISS' then
      redis.call('HSET', stats, 'wordCurrentStreak', 0)
    elseif kind == 'QUIZ_ROUND' then
      if event.correct then
        addNumber('quizCorrectCount', 1)
        local streak = numberField('quizCurrentStreak') + 1
        redis.call('HSET', stats, 'quizCurrentStreak', streak,
            'quizBestStreak', math.max(numberField('quizBestStreak'), streak))
      else
        redis.call('HSET', stats, 'quizCurrentStreak', 0)
      end
    elseif kind == 'TWO_TRUTHS_GUESS' then
      if event.correct then addNumber('truthsSpottedCount', 1) end
    elseif kind == 'TWO_TRUTHS_BLUFF' then
      if event.correct then addNumber('truthsBluffWinsCount', 1) end
    elseif kind == 'HOT_SEAT_TURN' then
      addNumber('hotSeatTurnsCount', 1)
    elseif kind == 'POLL_VOTE' then
      addNumber('pollsVotedCount', 1)
    elseif kind == 'STORY_LINE' then
      addNumber('storyLinesCount', 1)
    end
    redis.call('HSET', stats, 'updatedAt', math.max(numberField('updatedAt'), createdAt))
  end
end

redis.call('EXPIRE', seen, eventTtl)
return #events
