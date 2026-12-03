local previous = redis.call('HGET', KEYS[1], 'updated')
if ARGV[4] == 'ensure' then
  if not redis.call('HGET', KEYS[1], 'host') then
    redis.call('HSET', KEYS[1], 'host', ARGV[1], 'seats', ARGV[2], 'updated', ARGV[3])
  end
elseif not previous or tonumber(previous) <= tonumber(ARGV[3]) then
  redis.call('HSET', KEYS[1], 'host', ARGV[1], 'seats', ARGV[2], 'updated', ARGV[3])
end
redis.call('EXPIRE', KEYS[1], 86400)
return 'OK'
