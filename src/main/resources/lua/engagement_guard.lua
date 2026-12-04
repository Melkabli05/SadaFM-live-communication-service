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
if not present(user) then return {'NOT_IN_ROOM'} end
local moderator = user == host or redis.call('SISMEMBER', KEYS[3], user) == 1
local function seated(id)
  return redis.call('ZSCORE', KEYS[4], id) ~= false
end
local function revision()
  local rev = redis.call('HINCRBY', KEYS[1], 'revision', 1)
  redis.call('EXPIRE', KEYS[1], ttl)
  return rev
end
local function optional(value)
  if value ~= cjson.null then return value end
end

local function publicActivity(activity)
  if not activity then return nil end
  local visible = cjson.decode(cjson.encode(activity))
  visible.source = nil
  if visible.quizChain then
    visible.quizChain = {
      currentNumber=visible.quizChain.currentNumber,
      totalCount=visible.quizChain.totalCount,
      remainingCount=#visible.quizChain.queue,
      categoryLabel=visible.quizChain.categoryLabel
    }
  end
  if visible.type == 'TWO_TRUTHS' then
    if not visible.revealed then visible.oddIndex = nil end
    visible.revealed = nil
  elseif visible.type == 'QUIZ_ROUND' then
    if not visible.revealed then visible.answerIndex = nil end
    visible.revealed = nil
  elseif visible.type == 'WORD_CHALLENGE' then
    if not visible.revealed then visible.answerText = nil end
    visible.revealed = nil
  end
  return visible
end
