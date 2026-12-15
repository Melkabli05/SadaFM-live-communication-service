local activity = redis.call('GET', KEYS[2])
local meta = redis.call('HGET', KEYS[4], 'meta')
local poll = meta and cjson.decode(meta) or nil
local function publicActivity(value)
  if not value then return nil end
  local revealed = value.revealed
  value.source = nil
  if value.type == 'FINISH_SENTENCE' then
    local contributors = {}
    for userId, tally in pairs(value.storyContributors or {}) do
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
    local lineCount = value.storyLineCount or 0
    local targetBeats = 5
    value.storySummary = {
      lineCount=lineCount, targetBeats=targetBeats,
      progressPercent=math.min(100, math.floor(lineCount * 100 / targetBeats + 0.5)),
      goalReached=lineCount >= targetBeats, contributorCount=#contributors,
      totalPoints=value.storyTotalPoints or 0, contributors=#contributors > 0 and contributors or nil
    }
    value.storyLineSubmitted = value.storyLineTurn == (value.turn or 0)
    value.storyContributors = nil
    if value.storyLines and #value.storyLines == 0 then value.storyLines = nil end
    value.storyConsents = value.storyConsents or {}
    if value.status == 'COMPLETED' and KEYS[7] then
      local lines = {}
      for _, encoded in ipairs(redis.call('LRANGE', KEYS[7], 0, -1)) do
        table.insert(lines, cjson.decode(encoded))
      end
      if #lines > 0 then value.storyLines = lines end
    end
    value.storyLineCount = nil
    value.storyTotalPoints = nil
    value.storyLineTurn = nil
  end
  if value.quizChain then
    value.quizChain = {
      currentNumber=value.quizChain.currentNumber,
      totalCount=value.quizChain.totalCount,
      remainingCount=#value.quizChain.queue,
      categoryLabel=value.quizChain.categoryLabel
    }
  end
  if value.wordChain then
    value.wordChain = {
      currentNumber=value.wordChain.currentNumber,
      totalCount=value.wordChain.totalCount,
      remainingCount=#value.wordChain.queue,
      categoryLabel=value.wordChain.categoryLabel
    }
  end
  if value.type == 'TWO_TRUTHS' then
    if not value.revealed then value.oddIndex = nil end
    if not value.revealed then value.oddExplanation = nil end
    value.revealed = nil
  elseif value.type == 'QUIZ_ROUND' then
    if not value.revealed then value.answerIndex = nil end
    if not value.revealed then value.explanation = nil end
    value.revealed = nil
  elseif value.type == 'WORD_CHALLENGE' then
    if not value.revealed then value.answerText = nil end
    value.answerNormalized = nil
    value.wordHintMasks = nil
  end
  for _, guess in ipairs(value.wordGuesses or {}) do
    guess.text = nil
    guess.author = nil
  end
  if not revealed then value.outcomes = nil end
  value.revealed = nil
  return value
end
if poll then
  -- Lazy deadline close + masking. Keep in sync with publicPoll in
  -- engagement_poll_actions.lua: anonymous polls never expose voter ids,
  -- and hideResultsUntilClose masks counts (and voter lists) until close.
  if poll.status == 'OPEN' and poll.endsAt and tonumber(ARGV[2]) >= poll.endsAt then
    poll.status = 'CLOSED'
    redis.call('HSET', KEYS[4], 'meta', cjson.encode(poll))
    redis.call('HINCRBY', KEYS[1], 'revision', 1)
  end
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
    view.countA = tonumber(redis.call('HGET', KEYS[4], 'countA')) or 0
    view.countB = tonumber(redis.call('HGET', KEYS[4], 'countB')) or 0
    if not view.anonymous then
      local votersA, votersB = {}, {}
      local fields = redis.call('HGETALL', KEYS[4])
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
  poll = view
end
local storedGamification = redis.call('HGETALL', KEYS[5])
local players = {}
for index = 1, #storedGamification, 2 do
  local value = cjson.decode(storedGamification[index + 1])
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
local scoredPlayers = 0
local rank = 0
local previousPoints = nil
for _, value in ipairs(players) do
  if value.points > 0 then
    scoredPlayers = scoredPlayers + 1
    if previousPoints ~= value.points then rank = scoredPlayers end
    table.insert(leaderboard, {userId=value.userId, rank=rank, points=value.points})
    previousPoints = value.points
  end
end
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
  local previousScore = nil
  local modeRank = 0
  for index, entry in ipairs(entries) do
    if previousScore ~= entry.points then modeRank = index end
    entry.player[rankKey] = modeRank
    previousScore = entry.points
  end
end
assignRanks('quizPoints', 'quizRoundsPlayed', 'quizRank')
assignRanks('wordPoints', 'wordChallengesPlayed', 'wordRank')
assignRanks('truthsPoints', 'truthsRoundsPlayed', 'truthsRank')
assignRanks('storyPoints', 'storyLinesCount', 'storyRank')
-- A keyless Lua table may serialize as [] on Redis-compatible hosts.
-- Omit the optional object when there are no scores to read.
local gamification = nil
if #players > 0 then
  gamification = {players=players, leaderboard=#leaderboard > 0 and leaderboard or nil}
end
return cjson.encode({
  revision=tonumber(redis.call('HGET', KEYS[1], 'revision') or 0), serverNow=tonumber(ARGV[2]),
  activity=activity and publicActivity(cjson.decode(activity)) or nil, poll=poll,
  myGuess=tonumber(redis.call('HGET', KEYS[3], ARGV[1]) or ''),
  myPollVote=redis.call('HGET', KEYS[4], 'v:' .. ARGV[1]) or nil,
  microMicEnabled=redis.call('HGET', KEYS[1], 'microMic') == '1',
  gamification=gamification
})
