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
import io.curity.identityserver.plugins.jwt.JwtValidationException;
import io.curity.identityserver.plugins.jwt.JwtValidator;

/**
 * Verifies ID tokens issued by an upstream OpenID Connect provider to this client: signature, issuer, audience and
 * presence of a subject. {@code exp} and {@code nbf} are checked when present, without clock skew; a token without
 * {@code exp} is accepted.
 */
public final class IdTokenVerifier
{
    private final JwtValidator _jwtValidator;
    private final String _issuer;
    private final String _clientId;

    /**
     * @param jwtValidator validator holding the provider keys
     * @param issuer       the expected {@code iss} claim
     * @param clientId     the expected {@code aud} claim
     */
    public IdTokenVerifier(JwtValidator jwtValidator, String issuer, String clientId)
    {
        _jwtValidator = jwtValidator;
        _issuer = issuer;
        _clientId = clientId;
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
        return _jwtValidator.validateJwt(idToken, _issuer, _clientId);
    }
}
