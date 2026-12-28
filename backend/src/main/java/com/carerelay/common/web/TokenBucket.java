package com.carerelay.common.web;

/**
 * Token bucket: a visitor may spend a small burst at once, then only as fast as the bucket refills. Needs no list of
 * past requests, just two numbers per visitor.
 */
final class TokenBucket {
    private final double capacity;
    private final double perNano;
    private double tokens;
    private long last;

    TokenBucket(int capacity, java.time.Duration refillAll, long nowNanos) {
        this.capacity = capacity;
        this.perNano = (double) capacity / refillAll.toNanos();
        this.tokens = capacity;
        this.last = nowNanos;
    }

    synchronized boolean take(long nowNanos) {
        tokens = Math.min(capacity, tokens + (nowNanos - last) * perNano);
        last = nowNanos;
        if (tokens < 1) return false;
        tokens--;
        return true;
    }
}
