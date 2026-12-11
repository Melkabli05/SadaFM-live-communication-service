-- KEYS: presence, stage, hand-raise queue, comments, topic, muted users, banned users, grace lease, moderators, queue meta.
-- ARGV: presence cutoff, page size, stage cap, user ID, is host, comment cap, now, state TTL, room seats, entering.
local userId = ARGV[4]
local host = ARGV[5] == 'true'
local entering = ARGV[10] == 'true'

if redis.call('SISMEMBER', KEYS[7], userId) == 1 then
  return {-1}
end

if not entering then
  local score = redis.call('ZSCORE', KEYS[1], userId)
  if not score or tonumber(score) < tonumber(ARGV[1]) then
    return {-1}
  end
end

local onStage = redis.call('ZSCORE', KEYS[2], userId)
local entry = onStage and 1 or 0
if entering then
  if onStage then
    entry = entry + redis.call('DEL', KEYS[8])
  elseif host and redis.call('ZCARD', KEYS[2]) < tonumber(ARGV[9]) then
    redis.call('ZADD', KEYS[2], ARGV[7], userId)
    redis.call('ZREM', KEYS[3], userId)
    if KEYS[10] then redis.call('HDEL', KEYS[10], userId) end
    redis.call('EXPIRE', KEYS[2], ARGV[8])
    entry = 1
  end
end

local speakers = redis.call('ZRANGE', KEYS[2], 0, tonumber(ARGV[3]) - 1)
local seated = {}
local presentSpeakers = 0
for _, speaker in ipairs(speakers) do
  seated[speaker] = true
  local score = redis.call('ZSCORE', KEYS[1], speaker)
  if score and tonumber(score) >= tonumber(ARGV[1]) then
    presentSpeakers = presentSpeakers + 1
  end
end

local audience = {}
local pageSize = tonumber(ARGV[2])
local candidates = redis.call('ZREVRANGEBYSCORE', KEYS[1], '+inf', ARGV[1], 'LIMIT', 0, pageSize + tonumber(ARGV[3]) + 1)
for _, candidate in ipairs(candidates) do
  if not seated[candidate] then
    audience[#audience + 1] = candidate
    if #audience > pageSize then break end
  end
end

local isModerator = redis.call('SISMEMBER', KEYS[9], userId) == 1
local rawHands = redis.call('ZRANGE', KEYS[3], 0, -1)
local activeHands = {}
for _, id in ipairs(rawHands) do
  local score = redis.call('ZSCORE', KEYS[1], id)
  if score and tonumber(score) >= tonumber(ARGV[1]) and not seated[id] then
    activeHands[#activeHands + 1] = id
  else
    redis.call('ZREM', KEYS[3], id)
    if KEYS[10] then redis.call('HDEL', KEYS[10], id) end
  end
end

local hands = {}
if host or isModerator then
  for i = 1, math.min(#activeHands, pageSize) do
    hands[i] = activeHands[i]
  end
elseif redis.call('ZSCORE', KEYS[3], userId) then
  hands[1] = userId
end

-- Visible queue entries with real positions: "userId|position|MODE|INTENT|SHARE".
-- Same visibility as hands above (host/moderators: first page; others: self).
local queue = {}
local positionById = {}
for i, id in ipairs(activeHands) do positionById[id] = i end
for _, id in ipairs(hands) do
  local meta = KEYS[10] and redis.call('HGET', KEYS[10], id) or false
  queue[#queue + 1] = id .. '|' .. positionById[id] .. '|' .. (meta or 'STANDARD||0')
end

local participants = redis.call('ZCOUNT', KEYS[1], ARGV[1], '+inf')
return {entry, speakers, audience, participants, participants - presentSpeakers, #activeHands,
  hands, redis.call('LRANGE', KEYS[4], 0, tonumber(ARGV[6]) - 1), redis.call('GET', KEYS[5]),
  redis.call('SISMEMBER', KEYS[6], userId), isModerator and 1 or 0, queue}