local targets = redis.call('ZRANGE', KEYS[2], 0, -1)
for _, target in ipairs(targets) do redis.call('DEL', ARGV[1] .. target); redis.call('DEL', ARGV[2] .. target) end
return redis.call('DEL', unpack(KEYS))
