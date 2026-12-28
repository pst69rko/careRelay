package com.carerelay.common.web;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.error.ErrorCode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Limits what one address may do without signing in: many searches, few new requests or registrations. Counters live in
 * this process, which fits the single instance CareRelay runs as; several instances would need a shared store.
 */
@Component
class PublicRateLimitFilter extends OncePerRequestFilter {
    private final CareRelayProperties.RateLimits limits;
    private final JsonMapper json;
    private final Cache<String, TokenBucket> buckets = Caffeine.newBuilder().maximumSize(50_000)
            .expireAfterAccess(Duration.ofHours(1)).build();

    PublicRateLimitFilter(CareRelayProperties props, JsonMapper json) {
        this.limits = props.rateLimits();
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest r) {
        String path = r.getRequestURI();
        return !path.startsWith("/api/v1/public/") && !("POST".equals(r.getMethod()) && path.equals("/api/v1/patients"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        boolean read = "GET".equals(req.getMethod());
        long now = System.nanoTime();
        TokenBucket bucket = buckets.get((read ? "R:" : "W:") + req.getRemoteAddr(), k -> read
                ? new TokenBucket(limits.publicReadsPerMinute(), Duration.ofMinutes(1), now)
                : new TokenBucket(limits.publicWritesPerHour(), Duration.ofHours(1), now));
        if (bucket.take(now)) {
            chain.doFilter(req, res);
            return;
        }
        res.setStatus(429);
        res.setHeader("Retry-After", read ? "5" : "300");
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(res.getOutputStream(), new ApiError(ErrorCode.RATE_LIMITED.name(),
                "Too many requests. Please wait a little and try again.", TraceIdFilter.currentTraceId(), null, "WAIT", null));
    }
}
