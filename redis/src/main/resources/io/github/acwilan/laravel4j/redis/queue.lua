local entries, active, leased, failed = unpack(KEYS)
local operation, id = ARGV[1], ARGV[2]
local clock = redis.call('TIME')
local now = clock[1] * 1000 + math.floor(clock[2] / 1000)

local function lookup(jobId)
    local value = redis.call('HGET', entries, jobId)
    if value then return cjson.decode(value) end
end

local function save(jobId, job)
    redis.call('HSET', entries, jobId, cjson.encode(job))
end

local function archive(jobId, job, error)
    job.error = error
    job.failedAt = now
    job.token = nil
    redis.call('ZREM', active, jobId)
    redis.call('ZREM', leased, jobId)
    redis.call('ZADD', failed, now, jobId)
    save(jobId, job)
end

local function failure(jobId, job)
    return {jobId, job.type, job.payload, job.attempt, job.error, job.failedAt}
end

if operation == 'dispatch' then
    save(id, {type = ARGV[3], payload = ARGV[4], maxAttempts = tonumber(ARGV[5]),
        backoff = tonumber(ARGV[6]), attempt = 0})
    redis.call('ZADD', active, now, id)
elseif operation == 'poll' then
    local candidates = redis.call('ZRANGEBYSCORE', active, '-inf', now, 'LIMIT', 0, 1)
    local jobId = candidates[1]
    if not jobId then return {} end
    local job = lookup(jobId)
    if job.attempt == job.maxAttempts then
        archive(jobId, job, 'Final attempt lease expired')
        return {1}
    end
    job.attempt = job.attempt + 1
    job.token = ARGV[3]
    local deadline = now + tonumber(ARGV[4])
    redis.call('ZADD', active, deadline, jobId)
    redis.call('ZADD', leased, deadline, jobId)
    save(jobId, job)
    return {jobId, job.type, job.payload, job.attempt}
elseif operation == 'complete' or operation == 'fail' then
    local job = lookup(id)
    if not job or job.token ~= ARGV[3] then return 0 end
    if tonumber(redis.call('ZSCORE', leased, id)) <= now then return 0 end
    if operation == 'complete' then
        redis.call('ZREM', active, id)
        redis.call('ZREM', leased, id)
        redis.call('HDEL', entries, id)
    elseif job.attempt == job.maxAttempts then
        archive(id, job, ARGV[4])
    else
        job.token = nil
        redis.call('ZREM', leased, id)
        redis.call('ZADD', active, now + job.backoff, id)
        save(id, job)
    end
elseif operation == 'status' then
    local future = '(' .. now
    local inFlight = redis.call('ZCOUNT', leased, future, '+inf')
    return {redis.call('ZCOUNT', active, '-inf', now), inFlight,
        redis.call('ZCOUNT', active, future, '+inf') - inFlight, redis.call('ZCARD', failed)}
elseif operation == 'failed' then
    local job = lookup(id)
    if not job or not job.error then return {} end
    return failure(id, job)
elseif operation == 'list' then
    local ids = redis.call('ZREVRANGE', failed, 0, tonumber(id) - 1)
    local result = {}
    for _, jobId in ipairs(ids) do
        table.insert(result, failure(jobId, lookup(jobId)))
    end
    return result
elseif operation == 'retry' then
    local job = lookup(id)
    if not job or not job.error then return 0 end
    job.attempt = 0
    job.error = nil
    job.failedAt = nil
    redis.call('ZREM', failed, id)
    redis.call('ZADD', active, now, id)
    save(id, job)
    return 1
end
return 1
