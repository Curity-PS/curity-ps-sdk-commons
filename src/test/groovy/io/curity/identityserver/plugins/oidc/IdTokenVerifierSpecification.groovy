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

import io.curity.identityserver.plugins.jwt.JwksUriJwtValidator
import io.curity.identityserver.plugins.jwt.JwtValidationException
import io.curity.identityserver.test.utils.MockCibaProvider
import io.curity.identityserver.test.utils.TestHttpClient
import spock.lang.AutoCleanup
import spock.lang.Specification

class IdTokenVerifierSpecification extends Specification {

    @AutoCleanup
    MockCibaProvider provider = MockCibaProvider.start()

    JwksUriJwtValidator validator = new JwksUriJwtValidator(provider.jwksUri, new TestHttpClient())
    IdTokenVerifier verifier = new IdTokenVerifier(validator, provider.issuer, provider.clientId)

    def "A valid ID token is accepted"() {
        when:
        def claims = verifier.verify(idToken([:]))

        then:
        claims.subject == "user-1"
    }

    def "An expired ID token is rejected"() {
        when:
        verifier.verify(idToken([exp: now() - 60]))

        then:
        thrown(JwtValidationException)
    }

    def "An ID token for another audience is rejected"() {
        when:
        verifier.verify(idToken([aud: "other-client"]))

        then:
        thrown(JwtValidationException)
    }

    private String idToken(Map<String, Object> overrides) {
        Map<String, Object> claims = [
                iss: provider.issuer,
                aud: provider.clientId,
                sub: "user-1",
                iat: now(),
                exp: now() + 300
        ]
        claims.putAll(overrides)
        return provider.sign(claims.findAll { it.value != null })
    }

    private static long now() {
        return System.currentTimeMillis().intdiv(1000) as long
    }
}
