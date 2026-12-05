if #ARGV == 0 then return 0 end
return redis.call('HDEL', KEYS[1], unpack(ARGV))
