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

package io.curity.identityserver.plugins.oidc;

import io.curity.identityserver.plugins.attributes.ValidatedJwtAttributes;
import io.curity.identityserver.plugins.jwt.JwtTimeValidation;
import io.curity.identityserver.plugins.jwt.JwtValidationException;
import io.curity.identityserver.plugins.jwt.JwtValidator;

import java.time.Duration;
import java.util.Set;

/**
 * Verifies ID tokens issued by an upstream OpenID Connect provider to this client: signature, issuer, audience,
 * presence of a subject, and that {@code exp} is present and has not passed. A clock skew of
 * {@link #DEFAULT_ALLOWED_CLOCK_SKEW} is allowed unless configured otherwise.
 * <p>
 * The time based checks depend on {@link JwtValidator#validateJwt(String, String, String, Set, JwtTimeValidation)};
 * the validators in this library support it.
 */
public final class IdTokenVerifier
{
    /**
     * The clock skew allowed when validating {@code exp}, {@code nbf} and {@code iat}, unless configured otherwise.
     */
    public static final Duration DEFAULT_ALLOWED_CLOCK_SKEW = Duration.ofSeconds(60);

    private final JwtValidator _jwtValidator;
    private final String _issuer;
    private final String _clientId;
    private final JwtTimeValidation _timeValidation;

    /**
     * @param jwtValidator validator holding the provider keys
     * @param issuer       the expected {@code iss} claim
     * @param clientId     the expected {@code aud} claim
     */
    public IdTokenVerifier(JwtValidator jwtValidator, String issuer, String clientId)
    {
        this(jwtValidator, issuer, clientId, DEFAULT_ALLOWED_CLOCK_SKEW);
    }

    /**
     * @param jwtValidator     validator holding the provider keys
     * @param issuer           the expected {@code iss} claim
     * @param clientId         the expected {@code aud} claim
     * @param allowedClockSkew how much the clocks of the provider and this server may differ
     */
    public IdTokenVerifier(JwtValidator jwtValidator, String issuer, String clientId, Duration allowedClockSkew)
    {
        _jwtValidator = jwtValidator;
        _issuer = issuer;
        _clientId = clientId;
        _timeValidation = new JwtTimeValidation(allowedClockSkew, true);
    }

    /**
     * Create a verifier using the issuer and keys of a discovered provider.
     *
     * @param discovery the managed object holding the provider metadata
     * @param clientId  the client ID the tokens are issued to
     * @return a new verifier
     */
    public static IdTokenVerifier fromDiscovery(OpenIdDiscoveryManagedObject<?> discovery, String clientId)
    {
        return new IdTokenVerifier(discovery.getJwtValidator(), discovery.getIssuer(), clientId);
    }

    /**
     * Verify an ID token.
     *
     * @param idToken the ID token
     * @return the claims of the token
     * @throws JwtValidationException when the token is not valid
     */
    public ValidatedJwtAttributes verify(String idToken)
    {
        return _jwtValidator.validateJwt(idToken, _issuer, _clientId, Set.of(), _timeValidation);
    }
}
