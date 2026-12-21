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

package io.curity.identityserver.plugins.oidc

import io.curity.identityserver.plugins.ciba.CibaClient
import io.curity.identityserver.plugins.ciba.CibaTokenResult
import io.curity.identityserver.plugins.oauth.ClientAuthentication
import io.curity.identityserver.plugins.oauth.OAuthEndpointException
import io.curity.identityserver.test.utils.MockCibaProvider
import io.curity.identityserver.test.utils.TestHttpClient
import io.curity.identityserver.test.utils.TestJson
import spock.lang.AutoCleanup
import spock.lang.Specification

class UserInfoClientSpecification extends Specification {

    @AutoCleanup
    MockCibaProvider provider = MockCibaProvider.start()

    UserInfoClient client = new UserInfoClient(provider.userInfoEndpoint, new TestHttpClient(), new TestJson())

    def "Claims are fetched with the access token"() {
        given:
        provider.scriptNextAuthentication(MockCibaProvider.success(sub: "user-1", name: "Kari"))
        def accessToken = accessToken()

        expect:
        client.fetchClaims(accessToken) == [sub: "user-1", name: "Kari"]
    }

    def "A rejected access token results in an exception"() {
        when:
        client.fetchClaims("not-a-valid-token")

        then:
        def e = thrown(OAuthEndpointException)
        e.statusCode == 401
        e.error == "invalid_token"
    }

    private String accessToken() {
        def ciba = new CibaClient(provider.backchannelAuthenticationEndpoint, provider.tokenEndpoint,
                ClientAuthentication.clientSecretBasic(provider.clientId, provider.clientSecret),
                new TestHttpClient(), new TestJson())
        def authReqId = ciba.startAuthentication([scope: "openid"]).authReqId()
        return (ciba.pollToken(authReqId) as CibaTokenResult.Success).tokens().accessToken
    }
}
