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

package io.curity.identityserver.plugins.ciba

import spock.lang.Specification

import java.time.Duration
import java.time.Instant

class BackchannelRequestStateSpecification extends Specification {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z")

    def state = BackchannelRequestState.started("upstream", NOW, Duration.ofSeconds(60), Duration.ofSeconds(3))

    def "A new request can be polled right away and expires after its lifetime"() {
        expect:
        state.isPollDue(NOW)
        !state.isExpired(NOW.plusSeconds(59))
        state.isExpired(NOW.plusSeconds(60))
    }

    def "After a poll, the next poll is due one interval later"() {
        when:
        def polled = state.polledAt(NOW.plusSeconds(10))

        then:
        !polled.isPollDue(NOW.plusSeconds(12))
        polled.isPollDue(NOW.plusSeconds(13))
    }

    def "Slowing down increases the interval by 5 seconds for all later polls"() {
        when:
        def slowed = state.slowedDownAt(NOW)

        then:
        slowed.pollInterval() == Duration.ofSeconds(8)
        slowed.nextPollAt() == NOW.plusSeconds(8)
        slowed.polledAt(NOW.plusSeconds(8)).nextPollAt() == NOW.plusSeconds(16)
    }

    def "Copies are independent"() {
        when:
        def withData = state.withData("key", "value").withResponseAttributes([attr: "x"])

        then:
        withData.getData("key") == "value"
        withData.responseAttributes() == [attr: "x"]
        state.getData("key") == null
        state.responseAttributes().isEmpty()
    }
}
