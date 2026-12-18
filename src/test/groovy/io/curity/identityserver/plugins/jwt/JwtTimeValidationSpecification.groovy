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
import org.jose4j.jwk.JsonWebKey
import org.jose4j.jws.JsonWebSignature
import org.jose4j.jwt.JwtClaims
import org.jose4j.jwt.consumer.ErrorCodes
import org.jose4j.jwt.consumer.InvalidJwtException
import se.curity.identityserver.sdk.http.HttpHeaders
import se.curity.identityserver.sdk.http.HttpRequest
import se.curity.identityserver.sdk.http.HttpResponse
import se.curity.identityserver.sdk.service.HttpClient
import se.curity.identityserver.sdk.service.crypto.AsymmetricSignatureVerificationCryptoStore
import spock.lang.Shared
import spock.lang.Specification

import java.time.Duration

class JwtTimeValidationSpecification extends Specification {

    static final String ISSUER = "test-issuer"
    static final String AUDIENCE = "test-audience"

    @Shared
    RsaJsonWebKey key = RsaJwkGenerator.generateJwk(2048)

    static final List<String> VALIDATORS = ["configured key", "JWKS URI"]

    def "The existing methods keep accepting a token without exp (#type)"() {
        expect:
        validator(type).validateJwt(jwt(exp: null), ISSUER, AUDIENCE).subject == "user-1"
        validator(type).validateJwt(jwt(exp: null), ISSUER, AUDIENCE, Set.of(), JwtTimeValidation.DEFAULT).subject == "user-1"

        where:
        type << VALIDATORS
    }

    def "A token without exp is rejected when exp is required (#type)"() {
        when:
        validator(type).validateJwt(jwt(exp: null), ISSUER, AUDIENCE, Set.of(), new JwtTimeValidation(Duration.ZERO, true))

        then:
        def e = thrown(JwtValidationException)
        rejectedFor(e, ErrorCodes.EXPIRATION_MISSING)

        where:
        type << VALIDATORS
    }

    def "A token with exp is accepted when exp is required (#type)"() {
        expect:
        validator(type).validateJwt(jwt([:]), ISSUER, AUDIENCE, Set.of(), new JwtTimeValidation(Duration.ZERO, true))
                .subject == "user-1"

        where:
        type << VALIDATORS
    }

    def "Clock skew up to the allowed amount is tolerated (#type)"() {
        given:
        def timeValidation = new JwtTimeValidation(Duration.ofSeconds(60), false)

        expect:
        validator(type).validateJwt(jwt(nbf: now() + 30), ISSUER, AUDIENCE, Set.of(), timeValidation).subject == "user-1"
        validator(type).validateJwt(jwt(iat: now() - 300, exp: now() - 30), ISSUER, AUDIENCE, Set.of(), timeValidation).subject == "user-1"

        where:
        type << VALIDATORS
    }

    def "Clock skew beyond the allowed amount is rejected (#type)"() {
        when:
        validator(type).validateJwt(jwt(nbf: now() + 120), ISSUER, AUDIENCE, Set.of(),
                new JwtTimeValidation(Duration.ofSeconds(60), false))

        then:
        def e = thrown(JwtValidationException)
        rejectedFor(e, ErrorCodes.NOT_YET_VALID)

        where:
        type << VALIDATORS
    }

    def "Without clock skew, a token that is not yet valid is rejected (#type)"() {
        when:
        validator(type).validateJwt(jwt(nbf: now() + 30), ISSUER, AUDIENCE)

        then:
        def e = thrown(JwtValidationException)
        rejectedFor(e, ErrorCodes.NOT_YET_VALID)

        where:
        type << VALIDATORS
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

    /**
     * Make sure the token was rejected for its claims, not because the key could not be resolved.
     */
    private static boolean rejectedFor(JwtValidationException e, int errorCode) {
        assert e.cause instanceof InvalidJwtException
        assert ((InvalidJwtException) e.cause).hasErrorCode(errorCode)
        return true
    }

    private JwtValidator validator(String type) {
        switch (type) {
            case "configured key":
                def cryptoStore = Stub(AsymmetricSignatureVerificationCryptoStore) {
                    getPublicKey() >> key.publicKey
                }
                return new ConfiguredKeyJwtValidator(cryptoStore)
            case "JWKS URI":
                return new JwksUriJwtValidator(URI.create("https://issuer.example/jwks"), jwksHttpClient())
            default:
                throw new IllegalArgumentException(type)
        }
    }

    private HttpClient jwksHttpClient() {
        String jwks = """{"keys": [${key.toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY)}]}"""
        HttpResponse jwksResponse = Stub(HttpResponse) {
            statusCode() >> 200
            headers() >> HttpHeaders.build().create()
            body(_) >> jwks
        }
        HttpRequest jwksRequest = Stub(HttpRequest) {
            response() >> jwksResponse
        }
        HttpRequest.Builder requestBuilder = Stub(HttpRequest.Builder) {
            get() >> jwksRequest
        }
        return Stub(HttpClient) {
            request(_) >> requestBuilder
        }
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
