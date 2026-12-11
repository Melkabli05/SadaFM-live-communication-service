local target = data.target
local passKey, cooldownKey = KEYS[8], KEYS[16]
local maxSeats = tonumber(redis.call('HGET', KEYS[1], 'seats'))
if action == 'toggle' then
  if not moderator then return {'FORBIDDEN'} end
  redis.call('HSET', KEYS[1], 'microMic', data.enabled and '1' or '0')
  return {'OK', cjson.encode({revision=revision(), serverNow=now, microMicEnabled=data.enabled})}
end
if action == 'invite' or action == 'promote' then
  if not moderator then return {'FORBIDDEN'} end
elseif action == 'extend' then
  if not moderator and target ~= user then return {'FORBIDDEN'} end
elseif target ~= user then return {'FORBIDDEN'} end
if not present(target) then return {'ABSENT'} end
if action == 'extend' then
  local joined = redis.call('ZSCORE', KEYS[4], target)
  local existing = redis.call('HGET', KEYS[11], target)
  if not joined or not existing or cjson.decode(existing).joinedAt ~= tonumber(joined) then return {'NOT_SEATED'} end
  local expires = now + 30000
  redis.call('HSET', KEYS[11], target, cjson.encode({joinedAt=tonumber(joined), softExpiresAt=expires}))
  return {'OK', tostring(expires)}
end
local pending = redis.call('GET', passKey)
if action == 'respond' then
  if not pending then return {'NO_INVITE'} end
  local invite = cjson.decode(pending)
  if optional(data.id) and invite.id ~= data.id then return {'NO_INVITE'} end
  if not data.accept then
    redis.call('DEL', passKey)
    return {'DECLINED', invite.inviterId}
  end
elseif action == 'join' and redis.call('HGET', KEYS[1], 'microMic') ~= '1' then return {'FORBIDDEN'}
elseif action == 'invite' then
  if pending then return {'MIC_INVITE_TOO_FAST'} end
end
if seated(target) then return {'ON_STAGE'} end
if redis.call('ZCARD', KEYS[4]) >= maxSeats then return {'FULL'} end
if action == 'invite' then
  local claimed = redis.call('SET', cooldownKey, '1', 'NX', 'EX', 60)
  if not claimed then return {'MIC_INVITE_TOO_FAST'} end
  local invite = {id=data.id, inviterId=user, expiresAt=now+60000, note=optional(data.note)}
  redis.call('SET', passKey, cjson.encode(invite), 'EX', 60)
  redis.call('ZADD', KEYS[9], now+60000, target)
  redis.call('EXPIRE', KEYS[9], ttl)
  return {'OK', cjson.encode({revision=revision(), serverNow=now, invite=invite})}
end
local queued = redis.call('ZSCORE', KEYS[10], target)
if action == 'promote' and not queued then return {'NOT_QUEUED'} end
local joined = tostring(now)
local outcome = claim_seat(KEYS[4], KEYS[10], KEYS[12], KEYS[13], target, maxSeats, joined, ttl, KEYS[11], KEYS[20])
if outcome ~= 2 then return {'FULL'} end
local softExpires = 0
if action ~= 'respond' then
  softExpires = now + 30000
  redis.call('HSET', KEYS[11], target, cjson.encode({joinedAt=now, softExpiresAt=softExpires}))
  redis.call('EXPIRE', KEYS[11], ttl)
else
  redis.call('DEL', passKey)
end
redis.call('SADD', KEYS[14], target)
redis.call('EXPIRE', KEYS[14], ttl)
redis.call('SREM', KEYS[15], target)
return {'SEATED', joined, tostring(softExpires), queued or '', pending or ''}
