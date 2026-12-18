/*
 * Copyright 2026 Curity AB
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.curity.identityserver.test.utils

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * A {@link Clock} that only moves when told to, for testing time dependent code such as polling intervals and
 * token expiry.
 */
final class TestClock extends Clock {
    private volatile Instant _now

    TestClock(Instant start = Instant.parse("2026-01-01T00:00:00Z")) {
        _now = start
    }

    /**
     * Move the clock forward.
     *
     * @param duration how far
     * @return this clock
     */
    TestClock advance(Duration duration) {
        _now = _now.plus(duration)
        return this
    }

    @Override
    Instant instant() {
        return _now
    }

    @Override
    ZoneId getZone() {
        return ZoneOffset.UTC
    }

    @Override
    Clock withZone(ZoneId zone) {
        return this
    }
}
