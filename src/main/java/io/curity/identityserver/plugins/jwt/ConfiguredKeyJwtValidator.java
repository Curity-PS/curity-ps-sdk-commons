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

package io.curity.identityserver.plugins.jwt;

import io.curity.identityserver.plugins.attributes.ValidatedJwtAttributes;
import org.jose4j.jwt.consumer.InvalidJwtException;
import org.jose4j.jwt.consumer.JwtConsumer;
import org.jose4j.jwt.consumer.JwtConsumerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;
import se.curity.identityserver.sdk.service.crypto.AsymmetricSignatureVerificationCryptoStore;

import java.util.Set;

/**
 * Jwt Validator built to be used in a managed object.
 * If configured to use a JWKs URI, it will hold a reference to a @{link HttpsJwks} object that will keep the keys fresh
 */
public final class ConfiguredKeyJwtValidator implements JwtValidator
{
    private final AsymmetricSignatureVerificationCryptoStore _cryptoStore;

    private static final Logger _logger = LoggerFactory.getLogger(ConfiguredKeyJwtValidator.class);
    private static final Marker MASK = MarkerFactory.getMarker("MASK");

    /**
     * Constructor
     *
     * @param cryptoStore the asymmetric signature verification crypto store
     */
    public ConfiguredKeyJwtValidator(AsymmetricSignatureVerificationCryptoStore cryptoStore)
    {
        _cryptoStore = cryptoStore;
    }

    @Override
    public ValidatedJwtAttributes validateJwt(String jwt, String issuer, String audience, Set<String> excludedClaims)
    {
        return validateJwt(jwt, issuer, audience, excludedClaims, JwtTimeValidation.DEFAULT);
    }

    @Override
    public ValidatedJwtAttributes validateJwt(String jwt, String issuer, String audience, Set<String> excludedClaims,
                                              JwtTimeValidation timeValidation)
    {
        try
        {
            var claims = createJwtConsumer(issuer, audience, timeValidation).processToClaims(jwt);
            return ValidatedJwtAttributes.fromMap(claims.getClaimsMap(excludedClaims));
        }
        catch (InvalidJwtException e)
        {
            // The message of InvalidJwtException contains the claims of the token, which may be PII
            _logger.warn(MASK, "Invalid JWT: {}", e.getMessage());
            throw new JwtValidationException(e);
        }
    }

    private JwtConsumer createJwtConsumer(String issuer, String audience, JwtTimeValidation timeValidation)
    {
        var builder = new JwtConsumerBuilder()
                .setRequireSubject()
                .setExpectedAudience(audience)
                .setExpectedIssuer(issuer)
                .setVerificationKey(_cryptoStore.getPublicKey());

        builder.setAllowedClockSkewInSeconds((int) Math.min(Integer.MAX_VALUE,
                timeValidation.allowedClockSkew().toSeconds()));

        if (timeValidation.requireExpirationTime())
        {
            builder.setRequireExpirationTime();
        }

        return builder.build();
    }
}