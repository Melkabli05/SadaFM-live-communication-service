local activityKey, votes = KEYS[5], KEYS[6]
local encoded = redis.call('GET', activityKey)
local activity = encoded and cjson.decode(encoded) or nil
local function snapshot()
  return {revision=revision(), serverNow=now, activity=publicActivity(activity)}
end
local function save()
  redis.call('SET', activityKey, cjson.encode(activity), 'EX', ttl)
  return {'OK', cjson.encode(snapshot())}
end
if action == 'start' then
  if not moderator and not (data.type == 'TWO_TRUTHS' and seated(user)) then return {'FORBIDDEN'} end
  if optional(data.durationSeconds) and user ~= host then return {'HOST_ONLY'} end
  local speaker = optional(data.speakerUserId)
  if speaker and not seated(speaker) then return {'NOT_SEATED'} end
  if data.type == 'HOT_SEAT' and not speaker then
    speaker = seated(user) and user or host
  end
  redis.call('DEL', votes)
  activity = {id=data.id, type=data.type, authorId=user, startedAt=now, speakerUserId=speaker}
  if data.type == 'TWO_TRUTHS' then
    activity.statements = optional(data.statements)
    if activity.statements then
      redis.call('HSET', votes, 'answer', data.oddIndex)
      redis.call('EXPIRE', votes, ttl)
    end
  else
    activity.prompt = data.prompt
    if data.type == 'QUIZ_ROUND' then
      activity.options = data.options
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
        local durationSeconds = optional(data.durationSeconds)
        if durationSeconds then activity.quizChain.durationSeconds = durationSeconds end
      end
    elseif data.type == 'WORD_CHALLENGE' then
      activity.answerText = data.answerText
    end
    local durationSeconds = optional(data.durationSeconds)
    if durationSeconds then activity.endsAt = now + durationSeconds * 1000 end
    if data.type == 'FINISH_SENTENCE' or data.type == 'HOT_SEAT' then activity.turn = 1 end
  end
  return save()
end
if action == 'next' and activity and activity.type == 'HOT_SEAT' then
  local currentSpeaker = optional(activity.speakerUserId) or optional(activity.authorId) or host
  if not moderator and currentSpeaker ~= user then return {'TURN_LOCKED'} end
  if optional(data.speakerUserId) and not moderator then return {'FORBIDDEN'} end
elseif action ~= 'guess' and action ~= 'submit' and action ~= 'reveal' and not moderator then
  return {'FORBIDDEN'}
end
if not activity and action ~= 'clear' then return {'ROUND_CHANGED'} end
if activity and optional(data.id) and activity.id ~= data.id then return {'ROUND_CHANGED'} end
if action == 'clear' then
  redis.call('DEL', activityKey, votes)
  return {'OK', cjson.encode({revision=revision(), serverNow=now, activity=nil})}
end
if action == 'quiz-stop' then
  if activity.type ~= 'QUIZ_ROUND' or not activity.quizChain then return {'ROUND_CHANGED'} end
  activity.quizChain = nil
  return save()
end
if action == 'quiz-next' then
  if activity.type ~= 'QUIZ_ROUND' or not activity.quizChain or #activity.quizChain.queue == 0 then
    return {'ROUND_CHANGED'}
  end
  local chain = activity.quizChain
  local nextQuiz = table.remove(chain.queue, 1)
  redis.call('DEL', votes)
  redis.call('HSET', votes, 'answer', nextQuiz.answerIndex)
  redis.call('EXPIRE', votes, ttl)
  activity.id = data.nextId
  activity.authorId = user
  activity.prompt = nextQuiz.prompt
  activity.options = nextQuiz.options
  activity.answerIndex = nil
  activity.counts = nil
  activity.revealed = nil
  activity.startedAt = now
  activity.endsAt = nil
  local durationSeconds = optional(chain.durationSeconds)
  if durationSeconds then activity.endsAt = now + durationSeconds * 1000 end
  chain.currentNumber = chain.currentNumber + 1
  return save()
end
if action == 'next' then
  if activity.type ~= 'FINISH_SENTENCE' and activity.type ~= 'HOT_SEAT' then return {'ROUND_CHANGED'} end
  local speaker = optional(data.speakerUserId)
  if speaker and not seated(speaker) then return {'NOT_SEATED'} end
  if not speaker then
    local speakers = redis.call('ZRANGE', KEYS[4], 0, -1)
    if #speakers == 0 then return {'NOT_SEATED'} end
    local current = optional(activity.speakerUserId) or optional(activity.authorId)
    local rank = current and redis.call('ZRANK', KEYS[4], current)
    speaker = speakers[((rank or -1) + 1) % #speakers + 1]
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
  redis.call('HSET', votes, 'answer', data.oddIndex)
  redis.call('EXPIRE', votes, ttl)
  return save()
end
if guessable and not activity.statements and not activity.options then return {'ROUND_CHANGED'} end
if action == 'guess' then
  if not guessable then return {'ROUND_CHANGED'} end
  if not present(user) then return {'NOT_IN_ROOM'} end
  local choice = tonumber(data.choice)
  local optionCount = activity.options and #activity.options or #activity.statements
  if not choice or choice < 0 or choice >= optionCount then return {'INVALID_CHOICE'} end
  local previous = redis.call('HGET', votes, user)
  local choiceKey = tostring(choice)
  if previous ~= choiceKey then
    if previous then redis.call('HINCRBY', votes, 'count:' .. previous, -1) end
    redis.call('HINCRBY', votes, 'count:' .. choiceKey, 1)
    redis.call('HSET', votes, user, choiceKey)
  end
  redis.call('EXPIRE', votes, ttl)
  return {'VOTED'}
end
if not moderator and activity.authorId ~= user then return {'FORBIDDEN'} end
local answerIndex = tonumber(redis.call('HGET', votes, 'answer'))
if activity.type == 'QUIZ_ROUND' then
  activity.answerIndex = answerIndex
elseif activity.type == 'TWO_TRUTHS' then
  activity.oddIndex = answerIndex
end
activity.revealed = true
if guessable then
  local optionCount = activity.options and #activity.options or #activity.statements
  for i=0,optionCount-1 do activity.counts = activity.counts or {}; activity.counts[i+1] = tonumber(redis.call('HGET', votes, 'count:' .. i) or 0) end
end
return save()
