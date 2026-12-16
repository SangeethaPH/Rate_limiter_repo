# Distributed rate limiter lab

An interactive Java 21 and Redis playground for comparing token bucket and fixed window rate limiting. Two Java servers share per-client quotas through atomic Lua scripts. Send concurrent requests in the browser and watch how each algorithm handles bursts and retries.

## Quick start

From this directory run `docker compose up` and open http://127.0.0.1:8080 once both servers print their addresses. Stop with Ctrl+C and remove containers with `docker compose down`. After editing Java, HTML or Lua, restart both nodes with `docker compose restart a b`.

Alternatively start local Redis on 6379 and run `java Lab.java 8080` and `java Lab.java 8081` in separate terminals with JDK 21. No Maven required. Run `python3 test.py` while both are running for the integration checks.

## Experiments

1. Keep token, 5, 10, alice. Burst 10 across A and B. A fresh bucket allows five if the burst completes in under two seconds. Rows show issue order. Redis may process concurrent requests in a different order.
2. Wait two seconds. Send one. One token has accumulated. Wait ten seconds for a full bucket. Unused capacity never exceeds five.
3. Set period to 90 for slower refill. Exhaust Alice on A and immediately try B. Expect 429. Switch to Bob for a fresh budget. Changing algorithm, capacity or period also selects a different key. Returning to previous settings resumes that key.
4. Choose fixed, 5, 10. Burst until limited. Use the retry time to send another burst just after reset. Five requests just before and five just after the boundary can all pass in a short interval. A token bucket smooths the refill but still permits bursts. For an exact rolling ten-second cap consider a sliding log.
5. Stop Redis with `docker compose stop redis`. Both nodes return 503. Restart with `docker compose start redis`. A missing backend cannot establish whether quota remains. This demo fails closed. A fail-open policy would continue service but could overload a downstream dependency.

## Trace one request

    curl -i -X POST http://127.0.0.1:8080/hit/token/5/90/alice
    docker compose exec redis redis-cli HGETALL lab:token:5:90:alice
    docker compose exec redis redis-cli PTTL lab:token:5:90:alice

Read Lab.handle, then acquire, then limit.lua. Each JVM uses virtual threads. A synchronized Java method would only protect one JVM. Two servers could otherwise read the last token before either writes. Redis executes the short Lua script without interleaving another request. Redis TIME supplies one clock.

For 5 tokens per 90 seconds, each token costs 90,000 credit units. Start with 450,000. Spend 90,000 per success. Add 5 units per elapsed millisecond up to the cap. Refill happens on demand, so HGETALL shows the last saved state. Expiry after a full refill interval safely discards idle buckets. Fixed windows instead use a counter expiring at the next aligned boundary.

HTTP 200 means admitted. HTTP 429 includes Retry-After rounded up to seconds. JSON retryMs gives a finer estimate. Another request can take that slot first. Each algorithm takes constant work and storage per active key.

## Engineering trade-offs

Local learning only. Callers choose identity and limits to make experiments easy. In a service derive identity from authentication and policy from server configuration. Replace the small socket adapter with a pooled Redis client and cached scripts. A network timeout after execution may already have consumed quota. Avoid blind retries. A single Redis instance is a failure point, and a popular key still serializes on one shard.
