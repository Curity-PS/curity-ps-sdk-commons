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

import io.curity.identityserver.test.utils.TestJson
import io.curity.identityserver.test.utils.TestSessionManager
import se.curity.identityserver.sdk.attribute.Attribute
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

class BackchannelRequestStateStoreSpecification extends Specification {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z")

    TestSessionManager sessionManager = new TestSessionManager()
    BackchannelRequestStateStore store = new BackchannelRequestStateStore(sessionManager, new TestJson(), "test-ns")

    def "State survives a round trip through the session"() {
        given:
        def state = BackchannelRequestState.started("upstream-1", NOW, Duration.ofSeconds(120), Duration.ofSeconds(3))
                .polledAt(NOW)
                .withResponseAttributes([binding_message: "Snedig redning"])
                .withData("login_hint", "nin:123")

        when:
        store.save("curity-1", state)

        then:
        store.load("curity-1") == state
    }

    def "Saving replaces earlier state instead of adding to it"() {
        given:
        def state = BackchannelRequestState.started("upstream-1", NOW, Duration.ofSeconds(120), Duration.ofSeconds(3))

        when:
        store.save("curity-1", state)
        store.save("curity-1", state.polledAt(NOW))

        then:
        sessionManager.sessionAttributes.size() == 1
        store.load("curity-1").nextPollAt() == NOW.plusSeconds(3)
    }

    def "State of different requests is kept apart, and keys are made safe for attribute names"() {
        given:
        def first = BackchannelRequestState.started("upstream-1", NOW, Duration.ofSeconds(120), Duration.ofSeconds(3))
        def second = BackchannelRequestState.started("upstream-2", NOW, Duration.ofSeconds(120), Duration.ofSeconds(3))

        when: "Saving state for ids that only differ in characters that are unsafe in attribute names"
        store.save("a.b", first)
        store.save("a_b", second)

        then:
        store.load("a.b").upstreamRequestId() == "upstream-1"
        store.load("a_b").upstreamRequestId() == "upstream-2"
        sessionManager.sessionAttributes*.name*.simpleName.every { it ==~ /test-ns_[A-Za-z0-9_-]+/ }
    }

    def "Removed or missing state loads as null"() {
        given:
        store.save("curity-1", BackchannelRequestState.started("u", NOW, Duration.ofSeconds(1), Duration.ofSeconds(1)))

        when:
        store.remove("curity-1")

        then:
        store.load("curity-1") == null
        store.load("never-saved") == null
    }

    def "Unreadable state is discarded"() {
        given:
        def key = "test-ns_" + Base64.urlEncoder.withoutPadding().encodeToString("curity-1".bytes)
        sessionManager.put(Attribute.of(key, "not json"))

        expect:
        store.load("curity-1") == null
        sessionManager.sessionAttributes.isEmpty()
    }

    def "The namespace must be usable in an attribute name"() {
        when:
        new BackchannelRequestStateStore(sessionManager, new TestJson(), "bad.namespace")

        then:
        thrown(IllegalArgumentException)
    }
}
