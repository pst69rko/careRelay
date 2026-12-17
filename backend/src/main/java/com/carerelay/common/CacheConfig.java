package com.carerelay.common;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;

/**
 * Spring's cache abstraction, backed by Caffeine (an in-process cache). Cache names and limits are set in
 * application.yml ({@code spring.cache.*}). Code only uses {@code @Cacheable} / {@code @CacheEvict}, so a shared
 * cache such as Redis can replace Caffeine later without touching it.
 */
@Configuration
@EnableCaching
public class CacheConfig {
    public static final String ACTIVE_SESSIONS = "activeSessions";
}
