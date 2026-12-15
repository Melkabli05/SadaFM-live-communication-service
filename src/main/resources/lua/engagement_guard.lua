local user = ARGV[1]
local now = tonumber(ARGV[2])
local cutoff = tonumber(ARGV[3])
local action = ARGV[4]
local data = cjson.decode(ARGV[5])
local ttl = 86400
local host = redis.call('HGET', KEYS[1], 'host')
if not host then return {'ROOM_CLOSED'} end
local function present(id)
  return tonumber(redis.call('ZSCORE', KEYS[2], id) or 0) >= cutoff
end
local timerActor = action == 'timer' and data.system == true
if not timerActor and not present(user) then return {'NOT_IN_ROOM'} end
local moderator = user == host or redis.call('SISMEMBER', KEYS[3], user) == 1
local function seated(id)
  return redis.call('ZSCORE', KEYS[4], id) ~= false
end
-- Other updates (votes, guesses, microphone settings) cannot change the directory chip.
local directoryActions = {
  start=true, clear=true, timer=true, ['quiz-finish']=true, ['story-complete']=true,
  ['word-stop']=true, open=true, close=true
}
local function revision()
  local rev = redis.call('HINCRBY', KEYS[1], 'revision', 1)
  redis.call('EXPIRE', KEYS[1], ttl)
  if directoryActions[action] and ARGV[6] and ARGV[7] then
    publishDirectoryEngagement(KEYS[1], KEYS[5], KEYS[7], now, ARGV[6], ARGV[7])
  end
  return rev
end
local function optional(value)
  if value ~= cjson.null then return value end
end

local function newPlayer(id)
  return {
    userId=id, points=0, quizPoints=0, quizCorrectCount=0, quizStreak=0, quizBestStreak=0,
    truthsPoints=0, truthsSpottedCount=0, truthsStreak=0, truthsBluffWinsCount=0,
    pollsVotedCount=0, storyPoints=0, storyLinesCount=0, hotSeatTurnsCount=0,
    wordPoints=0, wordSolvesCount=0, wordStreak=0, wordBestStreak=0,
    quizRoundsPlayed=0, truthsRoundsPlayed=0, wordChallengesPlayed=0
  }
end

local function player(id)
  local encoded = redis.call('HGET', KEYS[17], id)
  local value = encoded and cjson.decode(encoded) or newPlayer(id)
  value.wordStreak = value.wordStreak or 0
  value.wordBestStreak = value.wordBestStreak or 0
  value.quizRoundsPlayed = value.quizRoundsPlayed or 0
  value.truthsRoundsPlayed = value.truthsRoundsPlayed or 0
  value.wordChallengesPlayed = value.wordChallengesPlayed or 0
  return value
end

local function savePlayer(value)
  redis.call('HSET', KEYS[17], value.userId, cjson.encode(value))
  redis.call('EXPIRE', KEYS[17], ttl)
end

local function roomGamification()
  local stored = redis.call('HGETALL', KEYS[17])
  local players = {}
  for index = 1, #stored, 2 do
    local value = cjson.decode(stored[index + 1])
    value.wordStreak = value.wordStreak or 0
    value.wordBestStreak = value.wordBestStreak or 0
    value.quizRoundsPlayed = value.quizRoundsPlayed or 0
    value.truthsRoundsPlayed = value.truthsRoundsPlayed or 0
    value.wordChallengesPlayed = value.wordChallengesPlayed or 0
    table.insert(players, value)
  end
  table.sort(players, function(left, right)
    if left.points == right.points then return left.userId < right.userId end
    return left.points > right.points
  end)
  local leaderboard = {}
  local function assignRanks(scoreKey, playedKey, rankKey)
    local entries = {}
    for _, value in ipairs(players) do
      if (value[playedKey] or 0) > 0 then
        table.insert(entries, {player=value, points=value[scoreKey] or 0})
      end
    end
    table.sort(entries, function(left, right)
      if left.points == right.points then return left.player.userId < right.player.userId end
      return left.points > right.points
    end)
    local previousPoints = nil
    local rank = 0
    for index, entry in ipairs(entries) do
      if previousPoints ~= entry.points then rank = index end
      entry.player[rankKey] = rank
      previousPoints = entry.points
    end
  end
  local scoredPlayers = 0
  local previousPoints = nil
  local rank = 0
  for _, value in ipairs(players) do
    if value.points > 0 then
      scoredPlayers = scoredPlayers + 1
      if previousPoints ~= value.points then rank = scoredPlayers end
      table.insert(leaderboard, {userId=value.userId, rank=rank, points=value.points})
      previousPoints = value.points
    end
  end
  assignRanks('quizPoints', 'quizRoundsPlayed', 'quizRank')
  assignRanks('wordPoints', 'wordChallengesPlayed', 'wordRank')
  assignRanks('truthsPoints', 'truthsRoundsPlayed', 'truthsRank')
  assignRanks('storyPoints', 'storyLinesCount', 'storyRank')
  -- Match the join snapshot: never serialize an empty gamification object.
  if #players == 0 then return nil end
  return {players=players, leaderboard=#leaderboard > 0 and leaderboard or nil}
end

local function pendingProgressEvents()
  local stored = redis.call('HGETALL', KEYS[18])
  local events = {}
  for index = 1, #stored, 2 do
    table.insert(events, cjson.decode(stored[index + 1]))
  end
  return #events > 0 and events or nil
end

local function queueProgressEvents(events)
  for _, event in ipairs(events) do
    redis.call('HSET', KEYS[18], event.eventId, cjson.encode(event))
  end
  if #events > 0 then redis.call('EXPIRE', KEYS[18], ttl) end
end

local function storySummary(activity)
  local contributors = {}
  for userId, tally in pairs(activity.storyContributors or {}) do
    table.insert(contributors, {
      userId=userId, lineCount=tally.lineCount, twistCount=tally.twistCount, points=tally.points
    })
  end
  table.sort(contributors, function(left, right)
    if left.points == right.points then
      if left.lineCount == right.lineCount then return left.userId < right.userId end
      return left.lineCount > right.lineCount
    end
    return left.points > right.points
  end)
  local lineCount = activity.storyLineCount or 0
  local targetBeats = 5
  return {
    lineCount=lineCount, targetBeats=targetBeats,
    progressPercent=math.min(100, math.floor(lineCount * 100 / targetBeats + 0.5)),
    goalReached=lineCount >= targetBeats, contributorCount=#contributors,
    totalPoints=activity.storyTotalPoints or 0, contributors=#contributors > 0 and contributors or nil
  }
end

local function publicActivity(activity)
  if not activity then return nil end
  local visible = cjson.decode(cjson.encode(activity))
  local revealed = visible.revealed
  visible.source = nil
  if visible.type == 'FINISH_SENTENCE' then
    visible.storySummary = storySummary(visible)
    visible.storyLineSubmitted = visible.storyLineTurn == (visible.turn or 0)
    visible.storyContributors = nil
    if visible.storyLines and #visible.storyLines == 0 then visible.storyLines = nil end
    visible.storyConsents = visible.storyConsents or {}
    if visible.status == 'COMPLETED' and KEYS[19] then
      -- Inline the full story only at completion: during play the 12-line
      -- window keeps broadcasts small; recap capture is incremental.
      local lines = {}
      for _, encoded in ipairs(redis.call('LRANGE', KEYS[19], 0, -1)) do
        table.insert(lines, cjson.decode(encoded))
      end
      if #lines > 0 then visible.storyLines = lines end
    end
    visible.storyLineCount = nil
    visible.storyTotalPoints = nil
    visible.storyLineTurn = nil
  end
  if visible.quizChain then
    visible.quizChain = {
      currentNumber=visible.quizChain.currentNumber,
      totalCount=visible.quizChain.totalCount,
      remainingCount=#visible.quizChain.queue,
      categoryLabel=visible.quizChain.categoryLabel
    }
  end
  if visible.wordChain then
    visible.wordChain = {
      currentNumber=visible.wordChain.currentNumber,
      totalCount=visible.wordChain.totalCount,
      remainingCount=#visible.wordChain.queue,
      categoryLabel=visible.wordChain.categoryLabel
    }
  end
  if visible.type == 'TWO_TRUTHS' then
    if not visible.revealed then visible.oddIndex = nil end
    if not visible.revealed then visible.oddExplanation = nil end
    visible.revealed = nil
  elseif visible.type == 'QUIZ_ROUND' then
    if not visible.revealed then visible.answerIndex = nil end
    if not visible.revealed then visible.explanation = nil end
    visible.revealed = nil
  elseif visible.type == 'WORD_CHALLENGE' then
    if not visible.revealed then visible.answerText = nil end
    visible.answerNormalized = nil
    visible.wordHintMasks = nil
  end
  for _, guess in ipairs(visible.wordGuesses or {}) do
    guess.text = nil
    guess.author = nil
  end
  if not revealed then visible.outcomes = nil end
  visible.revealed = nil
  return visible
end
