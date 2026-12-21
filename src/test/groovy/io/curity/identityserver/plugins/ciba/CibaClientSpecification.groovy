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
import io.curity.identityserver.plugins.oauth.OAuthEndpointException
import io.curity.identityserver.test.utils.MockCibaProvider
import io.curity.identityserver.test.utils.TestHttpClient
import io.curity.identityserver.test.utils.TestJson
import spock.lang.AutoCleanup
import spock.lang.Specification

import static io.curity.identityserver.test.utils.MockCibaProvider.denied
import static io.curity.identityserver.test.utils.MockCibaProvider.error
import static io.curity.identityserver.test.utils.MockCibaProvider.expired
import static io.curity.identityserver.test.utils.MockCibaProvider.pending
import static io.curity.identityserver.test.utils.MockCibaProvider.slowDown
import static io.curity.identityserver.test.utils.MockCibaProvider.success

class CibaClientSpecification extends Specification {

    @AutoCleanup
    MockCibaProvider provider = MockCibaProvider.start()

    CibaClient client = clientWith(ClientAuthentication.clientSecretBasic(provider.clientId, provider.clientSecret))

    def "Starting an authentication sends the parameters and returns the upstream request"() {
        when:
        def response = client.startAuthentication([scope: "openid", login_hint: "nin:123", acr_values: "idp:x"])

        then:
        response.authReqId()
        response.expiresIn() == 120
        response.interval() == 1
        response.body().auth_req_id == response.authReqId()

        and:
        provider.backchannelRequests == [[scope: "openid", login_hint: "nin:123", acr_values: "idp:x"]]
    }

    def "A missing interval is returned as null"() {
        given:
        provider.interval = null

        expect:
        client.startAuthentication([scope: "openid"]).interval() == null
    }

    def "A fractional interval is rounded up"() {
        given:
        provider.interval = 0.5

        expect:
        client.startAuthentication([scope: "openid"]).interval() == 1
    }

    def "client_secret_post authentication is supported"() {
        given:
        def postClient = clientWith(ClientAuthentication.clientSecretPost(provider.clientId, provider.clientSecret))

        when:
        postClient.startAuthentication([scope: "openid"])

        then:
        provider.backchannelRequests[0].client_id == provider.clientId
    }

    def "An error from the backchannel authentication endpoint is thrown with its error code"() {
        given:
        provider.rejectNextBackchannelRequest(400, "unknown_user_id", "No such user")

        when:
        client.startAuthentication([scope: "openid", login_hint: "nobody"])

        then:
        def e = thrown(OAuthEndpointException)
        e.statusCode == 400
        e.error == "unknown_user_id"
        e.errorDescription == "No such user"
    }

    def "Wrong client credentials result in invalid_client"() {
        given:
        def badClient = clientWith(ClientAuthentication.clientSecretBasic(provider.clientId, "wrong"))

        when:
        badClient.startAuthentication([scope: "openid"])

        then:
        def e = thrown(OAuthEndpointException)
        e.statusCode == 401
        e.error == "invalid_client"
    }

    def "Polling maps token endpoint responses to results"() {
        given:
        provider.scriptNextAuthentication(step)
        def authReqId = client.startAuthentication([scope: "openid"]).authReqId()

        when:
        def result = client.pollToken(authReqId)

        then:
        expectedType.isInstance(result)
        provider.tokenRequests[0] == [grant_type: CibaClient.GRANT_TYPE_CIBA, auth_req_id: authReqId]

        where:
        step                            | expectedType
        pending()                       | CibaTokenResult.Pending
        slowDown()                      | CibaTokenResult.SlowDown
        denied()                        | CibaTokenResult.Denied
        expired()                       | CibaTokenResult.Expired
        error(400, "invalid_grant")     | CibaTokenResult.Failed
        error(500, "server_error")      | CibaTokenResult.Failed
        success(sub: "user-1")          | CibaTokenResult.Success
    }

    def "The error_description of a pending response is kept"() {
        given:
        provider.scriptNextAuthentication(pending("Snedig redning"))
        def authReqId = client.startAuthentication([scope: "openid"]).authReqId()

        when:
        def result = client.pollToken(authReqId)

        then:
        result == new CibaTokenResult.Pending("Snedig redning")
    }

    def "A successful poll returns the tokens"() {
        given:
        provider.scriptNextAuthentication(pending(), success(sub: "user-1"))
        def authReqId = client.startAuthentication([scope: "openid"]).authReqId()

        when:
        def first = client.pollToken(authReqId)
        def second = client.pollToken(authReqId)

        then:
        first instanceof CibaTokenResult.Pending
        second instanceof CibaTokenResult.Success
        (second as CibaTokenResult.Success).tokens().accessToken
        (second as CibaTokenResult.Success).tokens().idToken
        (second as CibaTokenResult.Success).tokens().refreshToken == null
    }

    def "Failed results carry status and error"() {
        given:
        provider.scriptNextAuthentication(error(400, "invalid_grant", "unknown auth_req_id"))
        def authReqId = client.startAuthentication([scope: "openid"]).authReqId()

        expect:
        client.pollToken(authReqId) == new CibaTokenResult.Failed(400, "invalid_grant", "unknown auth_req_id")
    }

    private CibaClient clientWith(ClientAuthentication authentication) {
        return new CibaClient(provider.backchannelAuthenticationEndpoint, provider.tokenEndpoint, authentication,
                new TestHttpClient(), new TestJson())
    }
}
