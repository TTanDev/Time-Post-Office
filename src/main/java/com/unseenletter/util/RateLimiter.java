package com.unseenletter.util;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentLinkedDeque;

public class RateLimiter {

    private final Cache<String, ConcurrentLinkedDeque<Long>> timestamps;
    private final int maxRequests;
    private final long windowMs;

    public RateLimiter(int maxRequests, int windowSeconds) {
        this.maxRequests = maxRequests;
        this.windowMs = windowSeconds * 1000L;
        this.timestamps = Caffeine.newBuilder()
                .maximumSize(10000)
                .expireAfterAccess(windowSeconds * 2L, TimeUnit.SECONDS)
                .build();
    }

    public boolean tryAcquire(String key) {
        return tryAcquire(key, this.maxRequests, (int) (this.windowMs / 1000L));
    }

    public boolean tryAcquire(String key, int limit, int windowSeconds) {
        int effectiveLimit = Math.max(1, limit);
        long effectiveWindowMs = Math.max(1, windowSeconds) * 1000L;
        ConcurrentLinkedDeque<Long> deque = timestamps.get(key, k -> new ConcurrentLinkedDeque<>());
        synchronized (deque) {
            long now = System.currentTimeMillis();
            long windowStart = now - effectiveWindowMs;

            // 清理窗口外的旧时间戳
            while (!deque.isEmpty() && deque.peekFirst() < windowStart) {
                deque.pollFirst();
            }

            if (deque.size() >= effectiveLimit) {
                return false;
            }

            deque.addLast(now);
            return true;
        }
    }

    public int getRemaining(String key) {
        ConcurrentLinkedDeque<Long> deque = timestamps.getIfPresent(key);
        if (deque == null) {
            return maxRequests;
        }
        synchronized (deque) {
            long now = System.currentTimeMillis();
            long windowStart = now - windowMs;
            while (!deque.isEmpty() && deque.peekFirst() < windowStart) {
                deque.pollFirst();
            }
            return Math.max(0, maxRequests - deque.size());
        }
    }
}
