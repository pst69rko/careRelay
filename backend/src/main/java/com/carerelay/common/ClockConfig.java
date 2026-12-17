package com.carerelay.common;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Every service reads time from this injected clock, so tests and the demo clock can control it. */
@Configuration
public class ClockConfig {
    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return new com.carerelay.common.time.OffsetClock(Clock.systemUTC());
    }
}
