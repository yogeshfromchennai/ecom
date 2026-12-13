package com.shopkube.auth.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Test clock: fixed until advanced. Sub-second start so that second truncation (BR-6) is observable. */
public final class MutableClock extends Clock {

    public static final Instant START = Instant.parse("2026-12-11T10:00:00.500Z");

    private volatile Instant now = START;

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return now;
    }

    public void advance(Duration d) {
        now = now.plus(d);
    }

    public void reset() {
        now = START;
    }
}
