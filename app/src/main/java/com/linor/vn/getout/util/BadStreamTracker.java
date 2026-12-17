package com.linor.vn.getout.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory 5-minute TTL tracker for dead/failing stream URLs to enable fast Smart Failover.
 */
public final class BadStreamTracker {
    public static final long DEFAULT_TTL_MS = 5 * 60 * 1000L;

    public interface Clock {
        long nowMillis();
    }

    private static final BadStreamTracker INSTANCE = new BadStreamTracker(DEFAULT_TTL_MS, new Clock() {
        @Override
        public long nowMillis() {
            return System.currentTimeMillis();
        }
    });

    private final long ttlMs;
    private final Clock clock;
    private final ConcurrentHashMap<String, Long> failedUrls = new ConcurrentHashMap<>();

    public BadStreamTracker(long ttlMs, Clock clock) {
        this.ttlMs = ttlMs;
        this.clock = clock;
    }

    public static BadStreamTracker getInstance() {
        return INSTANCE;
    }

    public void markFailed(String url) {
        if (url == null || url.trim().isEmpty()) return;
        failedUrls.put(url.trim(), clock.nowMillis() + ttlMs);
        if (failedUrls.size() > 128) {
            pruneExpired();
        }
    }

    public void markSucceeded(String url) {
        if (url == null || url.trim().isEmpty()) return;
        failedUrls.remove(url.trim());
    }

    public boolean isRecentlyFailed(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        String key = url.trim();
        Long expiresAt = failedUrls.get(key);
        if (expiresAt == null) return false;
        if (clock.nowMillis() >= expiresAt) {
            failedUrls.remove(key);
            return false;
        }
        return true;
    }

    public void pruneExpired() {
        long now = clock.nowMillis();
        for (Map.Entry<String, Long> entry : failedUrls.entrySet()) {
            if (entry.getValue() <= now) {
                failedUrls.remove(entry.getKey());
            }
        }
    }

    public void clear() {
        failedUrls.clear();
    }

    public int size() {
        pruneExpired();
        return failedUrls.size();
    }
}
