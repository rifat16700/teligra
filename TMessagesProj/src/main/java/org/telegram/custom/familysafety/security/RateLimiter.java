package org.telegram.custom.familysafety.security;

import org.telegram.custom.familysafety.FamilySafetyConfig;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Enforces per-action cooldowns and per-minute sliding-window request limits against spam.
 */
public final class RateLimiter {

    public static final class Result {
        public final boolean allowed;
        public final String reason;

        Result(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason = reason;
        }
    }

    private final Map<String, Long> lastActionAt = new HashMap<>();
    private final Map<Long, Deque<Long>> senderWindow = new HashMap<>();

    public synchronized Result checkAndRecord(long senderUserId, String action) {
        FamilySafetyConfig cfg = FamilySafetyConfig.getInstance();
        long now = System.currentTimeMillis();

        int cooldownSec = cfg.getCooldownSeconds();
        String key = senderUserId + ":" + (action != null ? action : "");
        Long prev = lastActionAt.get(key);
        if (prev != null && (now - prev) < cooldownSec * 1000L) {
            long waitSec = Math.max(1L, ((cooldownSec * 1000L) - (now - prev) + 999L) / 1000L);
            return new Result(false, "Cooldown active (" + waitSec + "s left)");
        }

        Deque<Long> timestamps = senderWindow.get(senderUserId);
        if (timestamps == null) {
            timestamps = new ArrayDeque<>();
            senderWindow.put(senderUserId, timestamps);
        }
        long cutoff = now - 60_000L;
        while (!timestamps.isEmpty() && timestamps.peekFirst() < cutoff) {
            timestamps.pollFirst();
        }
        int maxPerMin = cfg.getMaxRequestsPerMinute();
        if (timestamps.size() >= maxPerMin) {
            return new Result(false, "Rate limit exceeded (" + maxPerMin + "/min)");
        }

        lastActionAt.put(key, now);
        timestamps.addLast(now);
        return new Result(true, "OK");
    }
}
