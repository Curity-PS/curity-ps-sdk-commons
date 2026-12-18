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

package io.curity.identityserver.plugins.jwt

import io.curity.identityserver.plugins.attributes.ValidatedJwtAttributes
import org.jose4j.jwk.RsaJsonWebKey
import org.jose4j.jwk.RsaJwkGenerator
import org.jose4j.jws.AlgorithmIdentifiers
import org.jose4j.jws.JsonWebSignature
import org.jose4j.jwt.JwtClaims
import se.curity.identityserver.sdk.service.crypto.AsymmetricSignatureVerificationCryptoStore
import spock.lang.Shared
import spock.lang.Specification

import java.time.Duration

class JwtTimeValidationSpecification extends Specification {

    static final String ISSUER = "test-issuer"
    static final String AUDIENCE = "test-audience"

    @Shared
    RsaJsonWebKey key = RsaJwkGenerator.generateJwk(2048)

    JwtValidator validator

    def setup() {
        def cryptoStore = Stub(AsymmetricSignatureVerificationCryptoStore) {
            getPublicKey() >> key.publicKey
        }
        validator = new ConfiguredKeyJwtValidator(cryptoStore)
    }

    def "The existing methods keep accepting a token without exp"() {
        expect:
        validator.validateJwt(jwt(exp: null), ISSUER, AUDIENCE).subject == "user-1"
        validator.validateJwt(jwt(exp: null), ISSUER, AUDIENCE, Set.of(), JwtTimeValidation.DEFAULT).subject == "user-1"
    }

    def "A token without exp is rejected when exp is required"() {
        when:
        validator.validateJwt(jwt(exp: null), ISSUER, AUDIENCE, Set.of(), new JwtTimeValidation(Duration.ZERO, true))

        then:
        thrown(JwtValidationException)
    }

    def "A token with exp is accepted when exp is required"() {
        expect:
        validator.validateJwt(jwt([:]), ISSUER, AUDIENCE, Set.of(), new JwtTimeValidation(Duration.ZERO, true))
                .subject == "user-1"
    }

    def "Clock skew up to the allowed amount is tolerated"() {
        given:
        def timeValidation = new JwtTimeValidation(Duration.ofSeconds(60), false)

        expect:
        validator.validateJwt(jwt(nbf: now() + 30), ISSUER, AUDIENCE, Set.of(), timeValidation).subject == "user-1"
        validator.validateJwt(jwt(iat: now() - 300, exp: now() - 30), ISSUER, AUDIENCE, Set.of(), timeValidation).subject == "user-1"
    }

    def "Clock skew beyond the allowed amount is rejected"() {
        when:
        validator.validateJwt(jwt(nbf: now() + 120), ISSUER, AUDIENCE, Set.of(),
                new JwtTimeValidation(Duration.ofSeconds(60), false))

        then:
        thrown(JwtValidationException)
    }

    def "Without clock skew, a token that is not yet valid is rejected"() {
        when:
        validator.validateJwt(jwt(nbf: now() + 30), ISSUER, AUDIENCE)

        then:
        thrown(JwtValidationException)
    }

    def "Validators that do not override the overload validate as before"() {
        given:
        def calls = []
        JwtValidator custom = { String jwt, String iss, String aud, Set<String> excluded ->
            calls << [jwt, iss, aud, excluded]
            ValidatedJwtAttributes.fromMap([sub: "user-1"])
        } as JwtValidator

        when:
        custom.validateJwt("token", ISSUER, AUDIENCE, Set.of("nbf"), new JwtTimeValidation(Duration.ofSeconds(60), true))

        then:
        calls == [["token", ISSUER, AUDIENCE, Set.of("nbf")]]
    }

    def "A negative clock skew is not allowed"() {
        when:
        new JwtTimeValidation(Duration.ofSeconds(-1), false)

        then:
        thrown(IllegalArgumentException)
    }

    private String jwt(Map<String, Object> overrides) {
        Map<String, Object> values = [iss: ISSUER, aud: AUDIENCE, sub: "user-1", iat: now(), exp: now() + 300]
        values.putAll(overrides)

        def claims = new JwtClaims()
        values.findAll { it.value != null }.each { name, value -> claims.setClaim(name, value) }

        def jws = new JsonWebSignature()
        jws.payload = claims.toJson()
        jws.key = key.privateKey
        jws.algorithmHeaderValue = AlgorithmIdentifiers.RSA_USING_SHA256
        return jws.compactSerialization
    }

    private static long now() {
        return System.currentTimeMillis().intdiv(1000) as long
    }
}
