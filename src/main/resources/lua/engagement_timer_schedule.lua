local roomId = ARGV[1]
local plan = ARGV[2]
if plan == '' then
  redis.call('ZREM', KEYS[1], roomId)
  redis.call('HDEL', KEYS[2], roomId)
else
  redis.call('HSET', KEYS[2], roomId, plan)
  redis.call('ZADD', KEYS[1], tonumber(ARGV[3]), roomId)
  redis.call('EXPIRE', KEYS[2], 86400)
end
return 1
