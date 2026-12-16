-- One key per experiment. Redis runs this whole decision atomically.
local key = KEYS[1]
local mode, cap, period = ARGV[1], tonumber(ARGV[2]), tonumber(ARGV[3])
local t = redis.call('TIME')
local now = t[1]*1000 + math.floor(t[2]/1000)
if mode == 'fixed' then
    local reset = period - now % period
    local count = redis.call('INCR', key)
    if count == 1 then redis.call('PEXPIRE', key, reset) end
    if count > cap then return {0,0,reset} end
    return {1,cap-count,0}
end

-- Integer credit units. One token costs period units, earn cap units/ms.
local state = redis.call('HMGET', key, 'credit', 'at')
local full = cap * period
local last = tonumber(state[2]) or now
local elapsed = math.max(0, math.min(period, now-last))
local credit = math.min(full, (tonumber(state[1]) or full) + elapsed*cap)
local allowed, wait = 0, 0
if credit >= period then
    allowed = 1
    credit = credit - period
else
    wait = math.ceil((period-credit)/cap)
end
redis.call('HSET', key, 'credit', credit, 'at', math.max(now,last))
redis.call('PEXPIRE', key, period)
return {allowed,math.floor(credit/period),wait}
