-- KEYS[1] = stage zset, KEYS[2] = hand-raise queue zset, KEYS[3] = stage-invites zset, KEYS[4] = stage-invite TTL key, KEYS[5] = seat modes hash, KEYS[6] = queue meta hash
-- ARGV[1] = userId, ARGV[2] = max seats, ARGV[3] = now (epoch millis), ARGV[4] = state ttl seconds
-- Atomically verifies and consumes the invite, seats the user if space remains, and clears pending invites if stage is full.
-- Returns: -1 = missing or expired invite, 0 = stage full, 1 = was already on stage, 2 = seated

if redis.call('ZSCORE', KEYS[1], ARGV[1]) then
  return claim_seat(KEYS[1], KEYS[2], KEYS[3], KEYS[4], ARGV[1], ARGV[2], ARGV[3], ARGV[4], KEYS[5], KEYS[6])
end

redis.call('ZREMRANGEBYSCORE', KEYS[3], '-inf', tonumber(ARGV[3]) - 1)
local inviteScore = redis.call('ZSCORE', KEYS[3], ARGV[1])
local inviteExists = redis.call('EXISTS', KEYS[4])
if not inviteScore or inviteExists == 0 then
  redis.call('ZREM', KEYS[3], ARGV[1])
  redis.call('DEL', KEYS[4])
  return -1
end

return claim_seat(KEYS[1], KEYS[2], KEYS[3], KEYS[4], ARGV[1], ARGV[2], ARGV[3], ARGV[4], KEYS[5], KEYS[6])
