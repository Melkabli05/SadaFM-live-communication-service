local lock = redis.call('HGET', KEYS[3], ARGV[1])
if lock and string.sub(lock, 1, string.len(ARGV[3])) == ARGV[3] then
  if ARGV[4] == '1' and redis.call('HGET', KEYS[2], ARGV[1]) == ARGV[2] then
    redis.call('HDEL', KEYS[2], ARGV[1])
    redis.call('ZREM', KEYS[1], ARGV[1])
  end
  redis.call('HDEL', KEYS[3], ARGV[1])
end
return 1
