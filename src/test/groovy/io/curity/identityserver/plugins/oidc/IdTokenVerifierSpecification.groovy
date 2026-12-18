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

import java.time.Duration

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

    def "An ID token without exp is rejected, although the plain validator accepts it"() {
        given:
        def token = idToken([exp: null])

        when:
        verifier.verify(token)

        then:
        thrown(JwtValidationException)

        and: "The existing validator behavior is unchanged"
        validator.validateJwt(token, provider.issuer, provider.clientId).subject == "user-1"
    }

    def "Clock skew up to the allowed amount is tolerated"() {
        expect:
        verifier.verify(idToken([nbf: now() + 30])).subject == "user-1"
    }

    def "Clock skew beyond the allowed amount is rejected"() {
        when:
        verifier.verify(idToken([nbf: now() + 120]))

        then:
        thrown(JwtValidationException)
    }

    def "The allowed clock skew is configurable"() {
        given:
        def strict = new IdTokenVerifier(validator, provider.issuer, provider.clientId, Duration.ZERO)

        when:
        strict.verify(idToken([nbf: now() + 30]))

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
