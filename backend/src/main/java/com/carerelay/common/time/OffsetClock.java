package com.carerelay.common.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The application clock: system UTC plus an offset that only the demo profile may change (F42, "controllable demo
 * clock in the demo profile only"). Every service reads time through the injected {@link Clock}, never
 * {@code Instant.now()}, so moving this clock moves deadlines, cutoffs and workers together.
 */
public class OffsetClock extends Clock {
    private final Clock base;
    private final AtomicReference<Duration> offset = new AtomicReference<>(Duration.ZERO);

    public OffsetClock(Clock base) {
        this.base = base;
    }

    @Override
    public ZoneId getZone() {
        return base.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return base.instant().plus(offset.get());
    }

    public void setNow(Instant target) {
        offset.set(Duration.between(base.instant(), target));
    }

    public void advance(Duration d) {
        offset.updateAndGet(o -> o.plus(d));
    }

    public void reset() {
        offset.set(Duration.ZERO);
    }

    public Duration offset() {
        return offset.get();
    }
}
