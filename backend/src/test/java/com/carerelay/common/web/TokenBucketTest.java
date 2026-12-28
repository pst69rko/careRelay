package com.carerelay.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class TokenBucketTest {
    @Test
    void allowsABurstThenOnlyTheRefillRate() {
        TokenBucket b = new TokenBucket(3, Duration.ofSeconds(30), 0);
        for (int i = 0; i < 3; i++) assertThat(b.take(0)).isTrue();
        assertThat(b.take(0)).isFalse();
        long ten = Duration.ofSeconds(10).toNanos() + 1;
        assertThat(b.take(ten)).isTrue();
        assertThat(b.take(ten)).isFalse();
        long day = Duration.ofDays(1).toNanos();
        for (int i = 0; i < 3; i++) assertThat(b.take(day)).as("never more than the capacity").isTrue();
        assertThat(b.take(day)).isFalse();
    }
}
