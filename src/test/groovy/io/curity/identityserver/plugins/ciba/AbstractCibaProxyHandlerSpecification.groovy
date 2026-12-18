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

import io.curity.identityserver.plugins.oauth.ClientAuthentication
import io.curity.identityserver.plugins.oidc.IdTokenVerifier
import io.curity.identityserver.plugins.oidc.OpenIdDiscoveryConfiguration
import io.curity.identityserver.plugins.oidc.OpenIdDiscoveryManagedObject
import io.curity.identityserver.plugins.oidc.UserInfoClient
import io.curity.identityserver.test.utils.MockCibaProvider
import io.curity.identityserver.test.utils.TestClock
import io.curity.identityserver.test.utils.TestHttpClient
import io.curity.identityserver.test.utils.TestJson
import io.curity.identityserver.test.utils.TestSessionManager
import se.curity.identityserver.sdk.Nullable
import se.curity.identityserver.sdk.authentication.BackchannelAuthenticationRequest
import se.curity.identityserver.sdk.errors.OAuthError
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Clock
import java.time.Duration

import static io.curity.identityserver.test.utils.MockCibaProvider.denied
import static io.curity.identityserver.test.utils.MockCibaProvider.error
import static io.curity.identityserver.test.utils.MockCibaProvider.expired
import static io.curity.identityserver.test.utils.MockCibaProvider.pending
import static io.curity.identityserver.test.utils.MockCibaProvider.slowDown
import static io.curity.identityserver.test.utils.MockCibaProvider.success
import static se.curity.identityserver.sdk.authentication.BackchannelAuthenticatorState.EXPIRED
import static se.curity.identityserver.sdk.authentication.BackchannelAuthenticatorState.FAILED
import static se.curity.identityserver.sdk.authentication.BackchannelAuthenticatorState.STARTED
import static se.curity.identityserver.sdk.authentication.BackchannelAuthenticatorState.SUCCEEDED

class AbstractCibaProxyHandlerSpecification extends Specification {

    static final String AUTH_REQ_ID = "curity-auth-req-id"

    @AutoCleanup
    MockCibaProvider provider = MockCibaProvider.start()

    TestJson json = new TestJson()
    TestClock clock = new TestClock()
    TestSessionManager sessionManager = new TestSessionManager()
    BackchannelRequestStateStore stateStore = new BackchannelRequestStateStore(sessionManager, json, "test")
    OpenIdDiscoveryManagedObject discovery

    def setup() {
        def discoveryConfiguration = Mock(OpenIdDiscoveryConfiguration) {
            getIssuer() >> URI.create(provider.issuer)
            getHttpClient() >> new TestHttpClient()
            getJson() >> json
        }
        discovery = new OpenIdDiscoveryManagedObject(discoveryConfiguration, discoveryConfiguration)
    }

    def "Starting sends the subclass parameters upstream and saves the state"() {
        given:
        def handler = handler()

        when:
        def result = handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        then:
        result.success
        result.responseAttributes.isEmpty()
        provider.backchannelRequests == [[scope: "openid profile", login_hint: "nin:123"]]

        and: "No poll is made when pollOnStart is false"
        provider.tokenRequests.isEmpty()

        and:
        stateStore.load(AUTH_REQ_ID).upstreamRequestId()
        stateStore.load(AUTH_REQ_ID).getData("hint") == "nin:123"
    }

    def "With pollOnStart, data from the first pending response is returned in the start response"() {
        given:
        provider.scriptNextAuthentication(pending("Snedig redning"))
        def handler = handler(pollOnStart: true)

        when:
        def result = handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        then:
        result.success
        responseAttributes(result.responseAttributes) == [binding_message: "Snedig redning"]
        provider.tokenRequests.size() == 1

        and: "The next poll waits for the interval"
        stateStore.load(AUTH_REQ_ID).nextPollAt() == clock.instant().plusSeconds(1)
    }

    def "With pollOnStart, a denied first poll fails the request"() {
        given:
        provider.scriptNextAuthentication(denied())

        expect:
        handler(pollOnStart: true).startAuthentication(AUTH_REQ_ID, request("nin:123")).errorCode == "access_denied"
    }

    def "A request rejected by the subclass is not sent upstream"() {
        when:
        def result = handler().startAuthentication(AUTH_REQ_ID, request("bad-hint"))

        then:
        result.error
        result.errorCode == "invalid_request"
        result.errorMessage == "login_hint must start with nin:"
        provider.backchannelRequests.isEmpty()
    }

    def "Client errors from upstream are passed on, others become server_error"() {
        given:
        provider.rejectNextBackchannelRequest(status, upstreamError, "description")

        when:
        def result = handler().startAuthentication(AUTH_REQ_ID, request("nin:123"))

        then:
        result.errorCode == expectedError
        stateStore.load(AUTH_REQ_ID) == null

        where:
        status | upstreamError     | expectedError
        400    | "unknown_user_id" | "unknown_user_id"
        400    | "invalid_request" | "invalid_request"
        401    | "invalid_client"  | "server_error"
        500    | "server_error"    | "server_error"
    }

    def "An unreachable upstream service results in server_error"() {
        given:
        def handler = handler()
        provider.close()

        expect:
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123")).errorCode == "server_error"
    }

    def "A pending request is STARTED and keeps returning the latest response attributes"() {
        given:
        provider.scriptNextAuthentication(pending("first"), pending("second"))
        def handler = handler(pollOnStart: true)
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when: "Checking before the interval has passed"
        def early = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then: "The upstream service is not polled and the cached attributes are returned"
        early.state == STARTED
        responseAttributes(early.responseAttributes) == [binding_message: "first"]
        provider.tokenRequests.size() == 1

        when: "Checking after the interval"
        clock.advance(Duration.ofSeconds(1))
        def later = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        later.state == STARTED
        responseAttributes(later.responseAttributes) == [binding_message: "second"]
        provider.tokenRequests.size() == 2
    }

    def "slow_down increases the polling interval"() {
        given:
        provider.scriptNextAuthentication(slowDown(), pending())
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        handler.checkAuthenticationStatus(AUTH_REQ_ID)
        clock.advance(Duration.ofSeconds(5))
        handler.checkAuthenticationStatus(AUTH_REQ_ID)

        then: "The second check is within the new 6 second interval and does not poll"
        provider.tokenRequests.size() == 1

        when:
        clock.advance(Duration.ofSeconds(1))
        handler.checkAuthenticationStatus(AUTH_REQ_ID)

        then:
        provider.tokenRequests.size() == 2
    }

    def "A successful upstream authentication returns the upstream sub and all claims"() {
        given:
        provider.scriptNextAuthentication(success(sub: "signicat-sub", name: "Kari Nordmann", nin: "17029012345",
                acr: "substantial", idp: "nbid"))
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:17029012345"))

        when:
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        result.state == SUCCEEDED

        and: "The subject is the upstream sub"
        def attributes = result.authenticationAttributesOrError
        attributes.subject == "signicat-sub"

        and: "User claims are subject attributes"
        attributes.subjectAttributes.get("name").value == "Kari Nordmann"
        attributes.subjectAttributes.get("nin").value == "17029012345"
        attributes.subjectAttributes.get("idp").value == "nbid"

        and: "Token and authentication claims are prefixed context attributes, not colliding with Curity's own"
        attributes.contextAttributes.get("upstream_acr").value == "substantial"
        attributes.contextAttributes.get("upstream_iss").value == provider.issuer
        attributes.contextAttributes.get("acr") == null
        attributes.subjectAttributes.get("iss") == null

        and: "The state is removed"
        stateStore.load(AUTH_REQ_ID) == null
    }

    def "Claims only available from userinfo are included"() {
        given:
        provider.claimsInIdToken = false
        provider.scriptNextAuthentication(success(sub: "signicat-sub", name: "Kari Nordmann"))
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        def attributes = handler.checkAuthenticationStatus(AUTH_REQ_ID).get().authenticationAttributesOrError

        then:
        attributes.subject == "signicat-sub"
        attributes.subjectAttributes.get("name").value == "Kari Nordmann"
    }

    def "Without a userinfo client, the ID token claims are used"() {
        given:
        provider.scriptNextAuthentication(success(sub: "signicat-sub", name: "Kari Nordmann"))
        def handler = handler(userInfo: false)
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        def attributes = handler.checkAuthenticationStatus(AUTH_REQ_ID).get().authenticationAttributesOrError

        then:
        attributes.subjectAttributes.get("name").value == "Kari Nordmann"
    }

    def "An ID token issued to another client fails the authentication"() {
        given:
        provider.scriptNextAuthentication(success(sub: "signicat-sub"))
        def verifier = new IdTokenVerifier(discovery.jwtValidator, discovery.issuer, "some-other-client")
        def handler = handler(idTokenVerifier: verifier)
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        expect:
        handler.checkAuthenticationStatus(AUTH_REQ_ID).get().state == FAILED
    }

    def "Terminal upstream results end the request"() {
        given:
        provider.scriptNextAuthentication(step)
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        result.state == expectedState
        stateStore.load(AUTH_REQ_ID) == null

        where:
        step                        | expectedState
        denied()                    | FAILED
        expired()                   | EXPIRED
        error(400, "invalid_grant") | FAILED
    }

    def "Attributes from an earlier pending response are kept when later ones carry no data"() {
        given:
        provider.scriptNextAuthentication(pending("Snedig redning"), pending())
        def handler = handler(pollOnStart: true)
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        clock.advance(Duration.ofSeconds(1))
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        provider.tokenRequests.size() == 2
        responseAttributes(result.responseAttributes) == [binding_message: "Snedig redning"]
    }

    def "slow_down keeps the previous response attributes without calling the hook"() {
        given:
        provider.scriptNextAuthentication(pending("first"), slowDown("not data"))
        def handler = handler(pollOnStart: true)
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        clock.advance(Duration.ofSeconds(1))
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        result.state == STARTED
        responseAttributes(result.responseAttributes) == [binding_message: "first"]
    }

    def "A failing response attribute hook keeps the previous attributes"() {
        given:
        provider.scriptNextAuthentication(pending("first"), pending("throw"))
        def handler = handler(pollOnStart: true)
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        clock.advance(Duration.ofSeconds(1))
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        result.state == STARTED
        responseAttributes(result.responseAttributes) == [binding_message: "first"]
    }

    def "With pollOnStart, results other than pending end the start"() {
        given:
        provider.scriptNextAuthentication(step)

        when:
        def result = handler(pollOnStart: true).startAuthentication(AUTH_REQ_ID, request("nin:123"))

        then:
        result.success == expectSuccess
        expectSuccess || result.errorCode == expectedError
        (stateStore.load(AUTH_REQ_ID) != null) == expectSuccess

        where:
        step                        | expectSuccess | expectedError
        slowDown()                  | true          | null
        expired()                   | false         | "server_error"
        error(400, "invalid_grant") | false         | "server_error"
        success(sub: "early")       | false         | "server_error"
    }

    def "Temporary upstream errors while polling keep the request STARTED"() {
        given:
        provider.scriptNextAuthentication(step, success(sub: "signicat-sub"))
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        def first = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()
        clock.advance(Duration.ofSeconds(1))
        def second = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        first.state == STARTED
        second.state == SUCCEEDED

        where:
        step << [error(500, "server_error"), error(503, "temporarily_unavailable"),
                 error(400, "temporarily_unavailable")]
    }

    def "A missing ID token fails the authentication when ID tokens are verified"() {
        given:
        provider.includeIdToken = false
        provider.scriptNextAuthentication(success(sub: "signicat-sub"))
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        expect:
        handler.checkAuthenticationStatus(AUTH_REQ_ID).get().state == FAILED
    }

    def "A userinfo subject that differs from the ID token subject fails the authentication"() {
        given:
        provider.userInfoOverrides = [sub: "someone-else"]
        provider.scriptNextAuthentication(success(sub: "signicat-sub"))
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        expect:
        handler.checkAuthenticationStatus(AUTH_REQ_ID).get().state == FAILED
    }

    def "A request past its expiry is EXPIRED without polling upstream"() {
        given:
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        clock.advance(Duration.ofSeconds(provider.expiresIn))
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        result.state == EXPIRED
        provider.tokenRequests.isEmpty()
        stateStore.load(AUTH_REQ_ID) == null
    }

    def "An unreachable upstream service while polling keeps the request STARTED"() {
        given:
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))
        provider.close()

        when:
        def result = handler.checkAuthenticationStatus(AUTH_REQ_ID).get()

        then:
        result.state == STARTED
        stateStore.load(AUTH_REQ_ID) != null
    }

    def "Unknown requests are reported as empty"() {
        expect:
        !handler().checkAuthenticationStatus("unknown").present
    }

    def "Cancelling removes the state"() {
        given:
        def handler = handler()
        handler.startAuthentication(AUTH_REQ_ID, request("nin:123"))

        when:
        handler.cancelAuthenticationRequest(AUTH_REQ_ID)

        then:
        stateStore.load(AUTH_REQ_ID) == null
        !handler.checkAuthenticationStatus(AUTH_REQ_ID).present
    }

    def "Either an ID token verifier or a userinfo client is required"() {
        when:
        new TestHandler(CibaClient.fromDiscovery(discovery, clientAuthentication(), json), null, null, stateStore,
                clock, false)

        then:
        thrown(IllegalArgumentException)
    }

    private TestHandler handler(Map options = [:]) {
        def cibaClient = CibaClient.fromDiscovery(discovery, clientAuthentication(), json)
        def verifier = options.containsKey("idTokenVerifier")
                ? options.idTokenVerifier as IdTokenVerifier
                : IdTokenVerifier.fromDiscovery(discovery, provider.clientId)
        def userInfoClient = options.userInfo == false ? null : UserInfoClient.fromDiscovery(discovery, json)

        return new TestHandler(cibaClient, verifier, userInfoClient, stateStore, clock, options.pollOnStart == true)
    }

    private ClientAuthentication clientAuthentication() {
        return ClientAuthentication.clientSecretBasic(provider.clientId, provider.clientSecret)
    }

    private static BackchannelAuthenticationRequest request(String loginHint) {
        return new BackchannelAuthenticationRequest(loginHint, null, null, null, [] as Set, null, null)
    }

    private static Map<String, String> responseAttributes(List attributes) {
        return attributes.collectEntries { [(it.name.value): it.value] }
    }

    private static final class TestHandler extends AbstractCibaProxyHandler {
        private final boolean _pollOnStart

        TestHandler(CibaClient cibaClient, @Nullable IdTokenVerifier idTokenVerifier,
                    @Nullable UserInfoClient userInfoClient, BackchannelRequestStateStore stateStore, Clock clock,
                    boolean pollOnStart) {
            super(cibaClient, idTokenVerifier, userInfoClient, stateStore, clock)
            _pollOnStart = pollOnStart
        }

        @Override
        protected Map<String, String> createUpstreamRequestParameters(String authReqId,
                                                                      BackchannelAuthenticationRequest request) {
            if (!request.subject.startsWith("nin:")) {
                throw new BackchannelRequestRejectedException(OAuthError.invalid_request,
                        "login_hint must start with nin:")
            }
            return [scope: "openid profile", login_hint: request.subject]
        }

        @Override
        protected Map<String, String> createPendingResponseAttributes(@Nullable String errorDescription,
                                                                      BackchannelRequestState state) {
            if (errorDescription == "throw") {
                throw new IllegalStateException("cannot parse")
            }
            return errorDescription == null ? state.responseAttributes() : [binding_message: errorDescription]
        }

        @Override
        protected boolean pollOnStart() {
            return _pollOnStart
        }

        @Override
        protected BackchannelRequestState onStarted(BackchannelAuthenticationRequest request,
                                                    BackchannelAuthenticationResponse response,
                                                    BackchannelRequestState state) {
            return state.withData("hint", request.subject)
        }
    }
}
