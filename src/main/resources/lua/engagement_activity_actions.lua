local activityKey, votes = KEYS[5], KEYS[6]
-- Full story lines live in their own append-only list (KEYS[19]) so the activity
-- blob, rewritten and broadcast on every action, only carries a 12-line window.
-- 200 lines x <=300 chars bounds the list; beyond that story-line is refused
-- instead of silently dropping the oldest line as the old 12-line cap did.
local storyLinesKey = KEYS[19]
local STORY_LINE_CAP = 200
local encoded = redis.call('GET', activityKey)
local activity = encoded and cjson.decode(encoded) or nil
local progressEvents = {}
local function snapshot()
  queueProgressEvents(progressEvents)
  return {revision=revision(), serverNow=now, activity=publicActivity(activity), gamification=roomGamification(),
    progressEvents=pendingProgressEvents()}
end
local function save()
  redis.call('SET', activityKey, cjson.encode(activity), 'EX', ttl)
  return {'OK', cjson.encode(snapshot())}
end
local function saveGuess()
  redis.call('SET', activityKey, cjson.encode(activity), 'EX', ttl)
  return {'OK', cjson.encode({
    revision=revision(), serverNow=now, activity=publicActivity(activity),
    progressEvents=pendingProgressEvents()
  })}
end
local function closeWordRound()
  if not activity or activity.type ~= 'WORD_CHALLENGE' or activity.revealed then return end
  local entries = redis.call('HGETALL', votes)
  for index = 1, #entries, 2 do
    local userId = string.match(entries[index], '^guessAt:(.+)$')
    if userId and not redis.call('HGET', votes, 'solver:' .. userId) then
      table.insert(progressEvents, {
        eventId=activity.id .. ':miss:' .. userId, userId=userId, activityId=activity.id,
        kind='WORD_MISS', correct=false, points=0, createdAt=now
      })
    end
  end
end
if action == 'timer' then
  if not timerActor or not activity or activity.id ~= data.id then return {'ROUND_CHANGED'} end
  local deadline = tonumber(data.deadline)
  if not deadline or now < deadline then return {'NOT_DUE'} end
  if data.phase == 'QUIZ_REVEAL' and activity.type == 'QUIZ_ROUND' and not activity.revealed
      and tonumber(activity.endsAt) == deadline then
    action = 'reveal'
  elseif data.phase == 'QUIZ_REVIEW' and activity.type == 'QUIZ_ROUND' and activity.revealed
      and tonumber(activity.quizReviewEndsAt) == deadline then
    action = activity.quizChain and #activity.quizChain.queue > 0 and 'quiz-next' or 'quiz-finish'
  else
    return {'ROUND_CHANGED'}
  end
end
if action == 'start' then
  if not moderator and not (data.type == 'TWO_TRUTHS' and seated(user)) then return {'FORBIDDEN'} end
  local durationSeconds = optional(data.durationSeconds)
  if durationSeconds and user ~= host then return {'HOST_ONLY'} end
  if data.type == 'QUIZ_ROUND' and not durationSeconds then durationSeconds = 15 end
  if data.type == 'WORD_CHALLENGE' and not durationSeconds then durationSeconds = 15 end
  local speaker = optional(data.speakerUserId)
  if speaker and not seated(speaker) then return {'NOT_SEATED'} end
  closeWordRound()
  if data.type == 'HOT_SEAT' and not speaker then
    speaker = seated(user) and user or host
  elseif data.type == 'FINISH_SENTENCE' and not speaker then
    if not seated(user) then speaker = redis.call('ZRANGE', KEYS[4], 0, 0)[1] end
    if not speaker then return {'NOT_SEATED'} end
  end
  redis.call('DEL', votes)
  if storyLinesKey then redis.call('DEL', storyLinesKey) end
  activity = {id=data.id, type=data.type, authorId=user, startedAt=now, speakerUserId=speaker}
  if data.type == 'TWO_TRUTHS' then
    activity.statements = optional(data.statements)
    activity.oddExplanation = optional(data.oddExplanation)
    if activity.statements then
      redis.call('HSET', votes, 'answer', data.oddIndex)
      redis.call('EXPIRE', votes, ttl)
    end
  else
    activity.prompt = data.prompt
    activity.flagAssetId = optional(data.flagAssetId)
    if data.type == 'HOT_SEAT' then
      activity.difficulty = optional(data.difficulty)
      activity.categoryLabel = optional(data.categoryLabel)
      activity.packLabel = optional(data.packLabel)
      activity.followUps = optional(data.followUps)
      activity.vocabHint = optional(data.vocabHint)
    end
    if data.type == 'FINISH_SENTENCE' then
      activity.status = 'ACTIVE'
      activity.storyLines = {}
      activity.storyContributors = {}
      -- userId -> INCLUDE_NAME|ANONYMOUS|EXCLUDE; absent = EXCLUDE from shared copies.
      -- Only the contributor themselves can set their entry (story-consent below).
      activity.storyConsents = {}
      activity.storyLineCount = 0
      activity.storyTotalPoints = 0
    end
    if data.type == 'QUIZ_ROUND' then
      activity.options = data.options
      activity.explanation = optional(data.explanation)
      redis.call('HSET', votes, 'answer', data.answerIndex)
      redis.call('EXPIRE', votes, ttl)
      local chain = optional(data.quizChain)
      if chain then
        activity.quizChain = {
          queue=chain.items,
          currentNumber=1,
          totalCount=#chain.items + 1,
          categoryLabel=chain.categoryLabel
        }
        if durationSeconds then activity.quizChain.durationSeconds = durationSeconds end
      end
    elseif data.type == 'WORD_CHALLENGE' then
      activity.answerText = data.answerText
      activity.answerNormalized = data.answerNormalized
      activity.wordHintMasks = data.wordHintMasks or {}
      activity.wordMask = activity.wordHintMasks[1]
      activity.revealedLettersCount = 0
      activity.canRevealWordHint = #activity.wordHintMasks > 2
      local chain = optional(data.wordChain)
      if chain then
        activity.wordChain = {
          queue=chain.items,
          currentNumber=1,
          totalCount=#chain.items + 1,
          categoryLabel=chain.categoryLabel
        }
        if durationSeconds then activity.wordChain.durationSeconds = durationSeconds end
      end
    end
    if durationSeconds then activity.endsAt = now + durationSeconds * 1000 end
    if data.type == 'FINISH_SENTENCE' or data.type == 'HOT_SEAT' then activity.turn = 1 end
  end
  return save()
end
if action == 'next' and activity and activity.type == 'HOT_SEAT' then
  local currentSpeaker = optional(activity.speakerUserId) or optional(activity.authorId) or host
  if not moderator and currentSpeaker ~= user then return {'TURN_LOCKED'} end
  if optional(data.speakerUserId) and not moderator then return {'FORBIDDEN'} end
elseif action == 'next' and activity and activity.type == 'FINISH_SENTENCE' then
  if not moderator and (activity.speakerUserId ~= user or not seated(user)) then return {'TURN_LOCKED'} end
  if optional(data.speakerUserId) and not moderator then return {'FORBIDDEN'} end
elseif action ~= 'guess' and action ~= 'submit' and action ~= 'reveal' and not moderator then
  if action ~= 'story-line' and action ~= 'word-guess' and action ~= 'story-consent' then
    return {'FORBIDDEN'}
  end
end
if not activity and action ~= 'clear' then return {'ROUND_CHANGED'} end
if activity and optional(data.id) and activity.id ~= data.id then return {'ROUND_CHANGED'} end
if action == 'clear' or action == 'quiz-finish' then
  if action == 'quiz-finish' and not timerActor then return {'FORBIDDEN'} end
  closeWordRound()
  redis.call('DEL', activityKey, votes)
  if storyLinesKey then redis.call('DEL', storyLinesKey) end
  activity = nil
  queueProgressEvents(progressEvents)
  return {'OK', cjson.encode({revision=revision(), serverNow=now, activity=nil,
    gamification=roomGamification(), progressEvents=pendingProgressEvents()})}
end
if action == 'reveal' and activity.type == 'QUIZ_ROUND' and not timerActor then
  return {'FORBIDDEN'}
end
if action == 'story-complete' then
  if activity.type ~= 'FINISH_SENTENCE' then return {'ROUND_CHANGED'} end
  if user ~= host then return {'HOST_ONLY'} end
  if activity.status == 'COMPLETED' then return {'ROUND_CHANGED'} end
  if (activity.storyLineCount or 0) < 1 then return {'ROUND_CHANGED'} end
  activity.status = 'COMPLETED'
  activity.completedAt = now
  activity.endsAt = nil
  -- publicActivity (engagement_guard.lua) inlines the full KEYS[19] list once
  -- COMPLETED, so every client can capture/export the whole story, not the window.
  return save()
end
if action == 'story-consent' then
  if activity.type ~= 'FINISH_SENTENCE' then return {'ROUND_CHANGED'} end
  local consent = tostring(data.consent or '')
  if consent ~= 'INCLUDE_NAME' and consent ~= 'ANONYMOUS' and consent ~= 'EXCLUDE' then
    return {'INVALID_CHOICE'}
  end
  -- Nobody consents for anyone else: only a contributor (or the starter author)
  -- may set their own entry, keyed by the authenticated user, never by payload.
  local isContributor = activity.authorId == user
      or (activity.storyContributors and activity.storyContributors[user] ~= nil)
  if not isContributor then return {'FORBIDDEN'} end
  activity.storyConsents = activity.storyConsents or {}
  activity.storyConsents[user] = consent
  return save()
end
if action == 'story-line' then
  local expectedTurn = optional(data.expectedTurn)
  if expectedTurn ~= nil and
     (not optional(data.id) or expectedTurn ~= (activity.turn or 0)) then
    return {'ROUND_CHANGED'}
  end
  if activity.type ~= 'FINISH_SENTENCE' or activity.status == 'COMPLETED' or not seated(user) then
    return {'ROUND_CHANGED'}
  end
  if storyLinesKey and redis.call('LLEN', storyLinesKey) >= STORY_LINE_CAP then
    return {'ROUND_CHANGED'}
  end
  if activity.speakerUserId ~= user then return {'TURN_LOCKED'} end
  if activity.storyLineTurn == (activity.turn or 0) then return {'ROUND_CHANGED'} end
  local text = tostring(data.text or '')
  local words = 0
  for _ in string.gmatch(text, '%S+') do words = words + 1 end
  if words == 0 then return {'ROUND_CHANGED'} end
  local lower = string.lower(text)
  local usedTwist = string.find(lower, 'plot twist', 1, true) or string.find(lower, 'out of nowhere', 1, true)
      or string.find(lower, 'before i could react', 1, true) or string.find(lower, 'turns out', 1, true)
      or string.find(lower, 'suddenly', 1, true) or string.find(lower, 'meanwhile', 1, true)
      or string.find(lower, 'instead', 1, true) or string.find(lower, 'unfortunately', 1, true)
      or string.find(lower, 'fortunately', 1, true)
  local points = 20
  local line = {
    id=data.lineId, userId=user, author=data.author, text=text, points=points,
    usedTwist=usedTwist and true or false, createdAt=now
  }
  if storyLinesKey then
    redis.call('RPUSH', storyLinesKey, cjson.encode(line))
    redis.call('EXPIRE', storyLinesKey, ttl)
  end
  -- Window only: full history is the KEYS[19] list above.
  activity.storyLines = activity.storyLines or {}
  if #activity.storyLines >= 12 then table.remove(activity.storyLines, 1) end
  table.insert(activity.storyLines, line)
  activity.storyLineTurn = activity.turn or 0
  activity.storyLineCount = (activity.storyLineCount or 0) + 1
  activity.storyTotalPoints = (activity.storyTotalPoints or 0) + points
  activity.storyContributors = activity.storyContributors or {}
  local contributor = activity.storyContributors[user] or {lineCount=0, twistCount=0, points=0}
  contributor.lineCount = contributor.lineCount + 1
  contributor.twistCount = contributor.twistCount + (usedTwist and 1 or 0)
  contributor.points = contributor.points + points
  activity.storyContributors[user] = contributor
  local stats = player(user)
  stats.points = stats.points + points
  stats.storyPoints = stats.storyPoints + points
  stats.storyLinesCount = stats.storyLinesCount + 1
  savePlayer(stats)
  table.insert(progressEvents, {
    eventId=data.lineId, userId=user, activityId=activity.id, kind='STORY_LINE', correct=true,
    points=points, createdAt=now
  })
  return save()
end
if action == 'word-guess' then
  if activity.type ~= 'WORD_CHALLENGE' or activity.revealed then return {'ROUND_CHANGED'} end
  if activity.authorId == user then return {'ROUND_CHANGED'} end
  local guess = tostring(data.normalizedGuess or '')
  local guessText = tostring(data.guessText or '')
  if guess == '' or guessText == '' then return {'ROUND_CHANGED'} end
  local previousAttempt = redis.call('HGET', votes, 'guessAt:' .. user)
  if previousAttempt and now - tonumber(previousAttempt) < 1500 then return {'GUESS_TOO_FAST'} end
  redis.call('HSET', votes, 'guessAt:' .. user, now)
  if not redis.call('HGET', votes, 'played:' .. user) then
    redis.call('HSET', votes, 'played:' .. user, '1')
    local stats = player(user)
    stats.wordChallengesPlayed = stats.wordChallengesPlayed + 1
    savePlayer(stats)
  end
  local isCorrect = guess == tostring(activity.answerNormalized or '')
  local rank = nil
  local points = nil
  local result = 'miss'
  local elapsedSeconds = (now - activity.startedAt) / 1000
  if isCorrect then
    local previousRank = redis.call('HGET', votes, 'solver:' .. user)
    if previousRank then
      return save()
    end
    rank = tonumber(redis.call('HINCRBY', votes, 'solverCount', 1))
    redis.call('HSET', votes, 'solver:' .. user, rank)
    points = math.max(20, (rank == 1 and 100 or rank == 2 and 75 or rank == 3 and 55 or 40) - math.min(35, (activity.revealedLettersCount or 0) * 10))
    result = 'solved'
    local stats = player(user)
    stats.points = stats.points + points
    stats.wordPoints = stats.wordPoints + points
    stats.wordSolvesCount = stats.wordSolvesCount + 1
    stats.wordStreak = stats.wordStreak + 1
    stats.wordBestStreak = math.max(stats.wordBestStreak, stats.wordStreak)
    stats.wordFastestSolveSec = stats.wordFastestSolveSec
        and math.min(stats.wordFastestSolveSec, elapsedSeconds) or elapsedSeconds
    savePlayer(stats)
    table.insert(progressEvents, {
      eventId=data.guessId, userId=user, activityId=activity.id, kind='WORD_SOLVE', correct=true,
      points=points, rank=rank, elapsedSeconds=elapsedSeconds, createdAt=now
    })
  end
  activity.wordGuesses = activity.wordGuesses or {}
  if #activity.wordGuesses >= 100 then table.remove(activity.wordGuesses, 1) end
  table.insert(activity.wordGuesses, {
    id=data.guessId, userId=user, author=data.author, text=guessText, result=result,
    rank=rank, points=points, elapsedSeconds=isCorrect and elapsedSeconds or nil, createdAt=now
  })
  redis.call('EXPIRE', votes, ttl)
  return save()
end
if action == 'word-hint' then
  if not moderator then return {'FORBIDDEN'} end
  if activity.type ~= 'WORD_CHALLENGE' or activity.revealed then return {'ROUND_CHANGED'} end
  local masks = activity.wordHintMasks or {}
  local nextCount = (activity.revealedLettersCount or 0) + 1
  if nextCount > #masks - 2 then return {'ROUND_CHANGED'} end
  activity.revealedLettersCount = nextCount
  activity.wordMask = masks[nextCount + 1]
  activity.canRevealWordHint = nextCount < #masks - 2
  return save()
end
if action == 'word-stop' then
  if activity.type ~= 'WORD_CHALLENGE' or not activity.wordChain then return {'ROUND_CHANGED'} end
  activity.wordChain = nil
  return save()
end
if action == 'quiz-next' then
  if not timerActor then return {'FORBIDDEN'} end
  if activity.type ~= 'QUIZ_ROUND' or not activity.revealed or not activity.quizChain or #activity.quizChain.queue == 0 then
    return {'ROUND_CHANGED'}
  end
  if activity.quizReviewEndsAt and now < activity.quizReviewEndsAt then return {'NOT_DUE'} end
  local chain = activity.quizChain
  local nextQuiz = table.remove(chain.queue, 1)
  redis.call('DEL', votes)
  redis.call('HSET', votes, 'answer', nextQuiz.answerIndex)
  redis.call('EXPIRE', votes, ttl)
  activity.id = data.nextId
  activity.authorId = user
  activity.prompt = nextQuiz.prompt
  activity.flagAssetId = optional(nextQuiz.flagAssetId)
  activity.options = nextQuiz.options
  activity.explanation = optional(nextQuiz.explanation)
  activity.answerIndex = nil
  activity.counts = nil
  activity.outcomes = nil
  activity.roundSummary = nil
  activity.revealed = nil
  activity.quizReviewEndsAt = nil
  activity.startedAt = now
  activity.endsAt = nil
  local durationSeconds = optional(chain.durationSeconds)
  if durationSeconds then activity.endsAt = now + durationSeconds * 1000 end
  chain.currentNumber = chain.currentNumber + 1
  return save()
end
if action == 'word-next' then
  if activity.type ~= 'WORD_CHALLENGE' or not activity.revealed or not activity.wordChain
      or #activity.wordChain.queue == 0 then
    return {'ROUND_CHANGED'}
  end
  local chain = activity.wordChain
  local nextWord = table.remove(chain.queue, 1)
  redis.call('DEL', votes)
  activity.id = data.nextId
  activity.prompt = nextWord.prompt
  activity.answerText = nextWord.answerText
  activity.answerNormalized = nextWord.answerNormalized
  activity.wordHintMasks = nextWord.wordHintMasks
  activity.wordMask = activity.wordHintMasks[1]
  activity.revealedLettersCount = 0
  activity.canRevealWordHint = #activity.wordHintMasks > 2
  activity.wordGuesses = nil
  activity.outcomes = nil
  activity.roundSummary = nil
  activity.revealed = nil
  activity.startedAt = now
  activity.endsAt = nil
  local durationSeconds = optional(chain.durationSeconds)
  if durationSeconds then activity.endsAt = now + durationSeconds * 1000 end
  chain.currentNumber = chain.currentNumber + 1
  return save()
end
if action == 'next' then
  local expectedTurn = optional(data.expectedTurn)
  if expectedTurn ~= nil and
     (not optional(data.id) or expectedTurn ~= (activity.turn or 0)) then
    return {'ROUND_CHANGED'}
  end
  if activity.type ~= 'FINISH_SENTENCE' and activity.type ~= 'HOT_SEAT' then return {'ROUND_CHANGED'} end
  if activity.status == 'COMPLETED' then return {'ROUND_CHANGED'} end
  local speaker = optional(data.speakerUserId)
  if speaker and not seated(speaker) then return {'NOT_SEATED'} end
  if not speaker then
    local speakers = redis.call('ZRANGE', KEYS[4], 0, -1)
    if #speakers == 0 then return {'NOT_SEATED'} end
    local current = optional(activity.speakerUserId) or optional(activity.authorId)
    local rank = current and redis.call('ZRANK', KEYS[4], current)
    speaker = speakers[((rank or -1) + 1) % #speakers + 1]
  end
  if activity.type == 'HOT_SEAT' then
    local completedSpeaker = optional(activity.speakerUserId) or optional(activity.authorId) or host
    local turnExpired = activity.endsAt and now >= activity.endsAt
    if completedSpeaker == user or turnExpired then
      local stats = player(completedSpeaker)
      stats.points = stats.points + 20
      stats.hotSeatTurnsCount = stats.hotSeatTurnsCount + 1
      savePlayer(stats)
      table.insert(progressEvents, {
        eventId=activity.id .. ':' .. tostring(activity.turn or 0), userId=completedSpeaker,
        activityId=activity.id, kind='HOT_SEAT_TURN', correct=true, points=20, createdAt=now
      })
    end
  end
  activity.turn = (activity.turn or 0) + 1
  activity.speakerUserId = speaker
  if activity.type == 'HOT_SEAT' and activity.endsAt then
    local duration = activity.endsAt - activity.startedAt
    activity.endsAt = now + duration
  end
  activity.startedAt = now
  return save()
end
local guessable = activity.type == 'TWO_TRUTHS' or activity.type == 'QUIZ_ROUND'
local revealable = guessable or activity.type == 'WORD_CHALLENGE'
if not revealable or activity.revealed then return {'ROUND_CHANGED'} end
if action == 'submit' then
  if activity.type ~= 'TWO_TRUTHS' then return {'ROUND_CHANGED'} end
  if not moderator and (not seated(user) or (activity.speakerUserId and activity.speakerUserId ~= user)) then return {'FORBIDDEN'} end
  if activity.statements then return {'ROUND_CHANGED'} end
  activity.authorId = user
  activity.statements = data.statements
  activity.oddExplanation = optional(data.oddExplanation)
  redis.call('HSET', votes, 'answer', data.oddIndex)
  redis.call('EXPIRE', votes, ttl)
  return save()
end
if guessable and not activity.statements and not activity.options then return {'ROUND_CHANGED'} end
if action == 'guess' then
  if not guessable then return {'ROUND_CHANGED'} end
  if not present(user) then return {'NOT_IN_ROOM'} end
  if activity.type == 'TWO_TRUTHS' and activity.authorId == user then return {'FORBIDDEN'} end
  local choice = tonumber(data.choice)
  local optionCount = activity.options and #activity.options or #activity.statements
  if not choice or choice < 0 or choice >= optionCount then return {'INVALID_CHOICE'} end
  local previous = redis.call('HGET', votes, user)
  local choiceKey = tostring(choice)
  if previous ~= choiceKey then
    local rateA = tonumber(redis.call('HGET', votes, 'rateA:' .. user) or 0)
    local rateB = tonumber(redis.call('HGET', votes, 'rateB:' .. user) or 0)
    if now - rateA < 3000 and now - rateB < 3000 then return {'CHOICE_TOO_FAST'} end
    if rateA < rateB then rateA = now else rateB = now end
    redis.call('HSET', votes, 'rateA:' .. user, rateA, 'rateB:' .. user, rateB)
    if previous then redis.call('HINCRBY', votes, 'count:' .. previous, -1) end
    redis.call('HINCRBY', votes, 'count:' .. choiceKey, 1)
    redis.call('HSET', votes, user, choiceKey, 'at:' .. user, now)
  end
  activity.counts = {}
  for index = 0, optionCount - 1 do
    activity.counts[index + 1] = tonumber(redis.call('HGET', votes, 'count:' .. index) or 0)
  end
  redis.call('EXPIRE', votes, ttl)
  return saveGuess()
end
if activity.type == 'QUIZ_ROUND' and activity.endsAt and now < activity.endsAt then return {'NOT_DUE'} end
if not moderator and activity.authorId ~= user then return {'FORBIDDEN'} end
if activity.type == 'WORD_CHALLENGE' then closeWordRound() end
local answerIndex = tonumber(redis.call('HGET', votes, 'answer'))
if activity.type == 'QUIZ_ROUND' then
  activity.answerIndex = answerIndex
elseif activity.type == 'TWO_TRUTHS' then
  activity.oddIndex = answerIndex
end
activity.revealed = true
if activity.type == 'QUIZ_ROUND' then
  local explanation = activity.explanation
  local hasExplanation = type(explanation) == 'string' and string.find(explanation, '%S') ~= nil
  activity.quizReviewEndsAt = now + (hasExplanation and 10000 or 5000)
end
if guessable then
  local optionCount = activity.options and #activity.options or #activity.statements
  for i=0,optionCount-1 do
    activity.counts = activity.counts or {}
    activity.counts[i+1] = tonumber(redis.call('HGET', votes, 'count:' .. i) or 0)
  end
  local answer = activity.type == 'QUIZ_ROUND' and activity.answerIndex or activity.oddIndex
  local entries = redis.call('HGETALL', votes)
  local voters = {}
  local totalVotes = 0
  local correctVotes = 0
  for index = 1, #entries, 2 do
    local key = entries[index]
    if key ~= 'answer' and not string.match(key, '^count:') and not string.match(key, '^at:')
        and not string.match(key, '^rate[AB]:') then
      local choice = tonumber(entries[index + 1])
      if choice then
        totalVotes = totalVotes + 1
        if choice == answer then correctVotes = correctVotes + 1 end
        table.insert(voters, {userId=key, choice=choice})
      end
    end
  end
  local fooled = totalVotes - correctVotes
  local accuracy = totalVotes > 0 and math.floor(correctVotes * 100 / totalVotes + 0.5) or 0
  activity.roundSummary = {totalVotes=totalVotes, correctCount=correctVotes, wrongCount=fooled, accuracyPercent=accuracy}
  local outcomes = {}
  if activity.type == 'TWO_TRUTHS' then
    local author = player(activity.authorId)
    author.truthsRoundsPlayed = author.truthsRoundsPlayed + 1
    local authorPoints = fooled > 0 and math.min(120, 40 + fooled * 25) or 0
    author.points = author.points + authorPoints
    author.truthsPoints = author.truthsPoints + authorPoints
    author.truthsBluffWinsCount = author.truthsBluffWinsCount + (fooled > 0 and 1 or 0)
    savePlayer(author)
    table.insert(outcomes, {
      userId=activity.authorId, activityId=activity.id, type=activity.type, role='AUTHOR',
      correct=fooled > 0, bluffWin=fooled > 0, points=authorPoints, totalPoints=author.points,
      basePoints=authorPoints, streakBonus=0,
      streak=0, bestStreak=0, totalVotes=totalVotes, correctCount=correctVotes,
      wrongCount=fooled, accuracyPercent=accuracy
    })
    table.insert(progressEvents, {
      eventId=activity.id .. ':author', userId=activity.authorId, activityId=activity.id,
      kind='TWO_TRUTHS_BLUFF', correct=fooled > 0, points=authorPoints, createdAt=now
    })
  end
  for _, vote in ipairs(voters) do
    local userId = vote.userId
    if not (activity.type == 'TWO_TRUTHS' and userId == activity.authorId) then
      local correct = vote.choice == answer
      local pickedAt = tonumber(redis.call('HGET', votes, 'at:' .. userId))
      local elapsed = pickedAt and math.max(0.5, (pickedAt - activity.startedAt) / 1000) or nil
      local stats = player(userId)
      local points = 0
      local basePoints = 0
      local streakBonus = 0
      local streak = stats.quizStreak
      local bestStreak = stats.quizBestStreak
      if activity.type == 'QUIZ_ROUND' then
        stats.quizRoundsPlayed = stats.quizRoundsPlayed + 1
        if correct then
          local speedBonus = elapsed and math.max(0, math.min(40, math.floor(40 - elapsed * 2.5 + 0.5))) or 15
          basePoints = 60 + speedBonus
          streakBonus = math.min(30, stats.quizStreak * 10)
          points = basePoints + streakBonus
          stats.quizStreak = stats.quizStreak + 1
          stats.quizBestStreak = math.max(stats.quizBestStreak, stats.quizStreak)
          stats.quizCorrectCount = stats.quizCorrectCount + 1
        else
          stats.quizStreak = 0
        end
        stats.quizPoints = stats.quizPoints + points
        streak = stats.quizStreak
        bestStreak = stats.quizBestStreak
      else
        stats.truthsRoundsPlayed = stats.truthsRoundsPlayed + 1
        if correct then
          local speedBonus = elapsed and math.max(0, math.min(35, math.floor(35 - elapsed * 2 + 0.5))) or 15
          points = 65 + speedBonus
          stats.truthsSpottedCount = stats.truthsSpottedCount + 1
          stats.truthsStreak = stats.truthsStreak + 1
        else
          stats.truthsStreak = 0
        end
        basePoints = points
        stats.truthsPoints = stats.truthsPoints + points
        streak = stats.truthsStreak
        bestStreak = stats.truthsStreak
      end
      stats.points = stats.points + points
      savePlayer(stats)
      table.insert(outcomes, {
        userId=userId, activityId=activity.id, type=activity.type, role='GUESSER',
        correct=correct, bluffWin=false, points=points, totalPoints=stats.points, streak=streak,
        basePoints=basePoints, streakBonus=streakBonus,
        bestStreak=bestStreak, totalVotes=totalVotes, correctCount=correctVotes,
        wrongCount=fooled, accuracyPercent=accuracy, elapsedSeconds=elapsed
      })
      table.insert(progressEvents, {
        eventId=activity.id .. ':' .. userId, userId=userId, activityId=activity.id,
        kind=activity.type == 'QUIZ_ROUND' and 'QUIZ_ROUND' or 'TWO_TRUTHS_GUESS',
        correct=correct, points=points, elapsedSeconds=elapsed, createdAt=now
      })
    end
  end
  activity.outcomes = #outcomes > 0 and outcomes or nil
end
return save()
