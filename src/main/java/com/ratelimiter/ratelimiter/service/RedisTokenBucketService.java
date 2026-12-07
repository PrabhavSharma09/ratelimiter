package com.ratelimiter.ratelimiter.service;


import com.ratelimiter.ratelimiter.config.RateLimiterProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

@Service
@RequiredArgsConstructor
public class RedisTokenBucketService {

    private final JedisPool jedisPool;
    private final RateLimiterProperties properties;

    private static final String TOKENS_KEY_PREFIX = "rate_limiter:tokens:";
    private static final String LAST_REFILL_KEY_PREFIX = "rate_limiter:last_refill:";

    // Keys are never kept for less than this, even for fast-refilling buckets.
    private static final long MIN_KEY_TTL_SECONDS = 60;

    //rate_limiter:tokens:192.168.1.100 --> Current Token Count
    //rate_limiter:last_refill:192.168.1.100 --> Last Refill Timestamp

    public boolean isAllowed(String clientId) {
        String tokenKey = TOKENS_KEY_PREFIX + clientId;

        try(Jedis jedis = jedisPool.getResource()) {
            refillTokens(clientId, jedis);

            String tokenStr = jedis.get(tokenKey);

            long currentTokens = tokenStr != null ? Long.parseLong(tokenStr) : properties.getCapacity();
            if(currentTokens <= 0){
                return false;
            }

            long decremented = jedis.decr(tokenKey);
            // DECR keeps the old TTL, but refresh it so an active client's key never expires mid-use.
            jedis.expire(tokenKey, keyTtlSeconds());
            return decremented >= 0;
        }
    }

    public long getCapacity(String clientId) {

        return properties.getCapacity();
    }

    public long getAvailableTokens(String clientId) {

        String tokenKey = TOKENS_KEY_PREFIX + clientId;

        try(Jedis jedis = jedisPool.getResource()) {

            refillTokens(clientId, jedis);
            String tokenStr = jedis.get(tokenKey);
            return tokenStr != null ? Long.parseLong(tokenStr) : properties.getCapacity();

        }
    }

    public void refillTokens(String clientId, Jedis jedis) {
        String tokenKey = TOKENS_KEY_PREFIX + clientId;
        String lastRefillKey = LAST_REFILL_KEY_PREFIX + clientId;
        long ttl = keyTtlSeconds();

        long now = System.currentTimeMillis();
        String lastRefillStr = jedis.get(lastRefillKey);

        if(lastRefillStr == null){
            jedis.setex(tokenKey, ttl, String.valueOf(properties.getCapacity()));
            jedis.setex(lastRefillKey, ttl, String.valueOf(now));
            return;
        }

        long lastRefillTime = Long.parseLong(lastRefillStr);
        long elapsedTime = now - lastRefillTime;

        long tokensToAdd = elapsedTime * properties.getRefillRate() / 1000;  //Convert msec to sec

        // Not enough time has passed for even one whole token. Keep lastRefill where it is,
        // so the partial time carries over to the next request instead of being thrown away.
        if(tokensToAdd <= 0){
            return;
        }

        String tokenStr = jedis.get(tokenKey);
        long  currentTokens = tokenStr != null ? Long.parseLong(tokenStr) : properties.getCapacity();
        long newTokens = Math.min(properties.getCapacity(), currentTokens + tokensToAdd);

        long newLastRefill;
        if(newTokens >= properties.getCapacity()){
            // Bucket is full: extra time can't be stored, so start counting from now.
            newLastRefill = now;
        } else {
            // Move forward only by the time that produced the tokens we added.
            newLastRefill = lastRefillTime + tokensToAdd * 1000 / properties.getRefillRate();
        }

        jedis.setex(tokenKey, ttl, String.valueOf(newTokens));
        jedis.setex(lastRefillKey, ttl, String.valueOf(newLastRefill));

    }

    // How long an idle client's keys live. After the bucket would be full again,
    // a missing key means the same thing as a full bucket, so keeping it longer is wasted memory.
    private long keyTtlSeconds() {
        long secondsToFill = (properties.getCapacity() + properties.getRefillRate() - 1) / properties.getRefillRate();
        return Math.max(MIN_KEY_TTL_SECONDS, secondsToFill + 1);
    }
}
