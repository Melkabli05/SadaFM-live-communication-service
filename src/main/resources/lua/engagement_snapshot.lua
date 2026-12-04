local activity = redis.call('GET', KEYS[2])
local meta = redis.call('HGET', KEYS[4], 'meta')
local poll = meta and cjson.decode(meta) or nil
local function publicActivity(value)
  if not value then return nil end
  value.source = nil
  if value.quizChain then
    value.quizChain = {
      currentNumber=value.quizChain.currentNumber,
      totalCount=value.quizChain.totalCount,
      remainingCount=#value.quizChain.queue,
      categoryLabel=value.quizChain.categoryLabel
    }
  end
  if value.type == 'TWO_TRUTHS' then
    if not value.revealed then value.oddIndex = nil end
    value.revealed = nil
  elseif value.type == 'QUIZ_ROUND' then
    if not value.revealed then value.answerIndex = nil end
    value.revealed = nil
  elseif value.type == 'WORD_CHALLENGE' then
    if not value.revealed then value.answerText = nil end
    value.revealed = nil
  end
  return value
end
if poll then
  poll.countA = tonumber(redis.call('HGET', KEYS[4], 'countA'))
  poll.countB = tonumber(redis.call('HGET', KEYS[4], 'countB'))
end
return cjson.encode({
  revision=tonumber(redis.call('HGET', KEYS[1], 'revision') or 0), serverNow=tonumber(ARGV[2]),
  activity=activity and publicActivity(cjson.decode(activity)) or nil, poll=poll,
  myGuess=tonumber(redis.call('HGET', KEYS[3], ARGV[1]) or ''),
  myPollVote=redis.call('HGET', KEYS[4], 'v:' .. ARGV[1]) or nil,
  microMicEnabled=redis.call('HGET', KEYS[1], 'microMic') == '1'
})
