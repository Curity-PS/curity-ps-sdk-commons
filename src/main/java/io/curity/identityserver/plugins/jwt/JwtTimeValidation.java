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

import java.time.Duration;
import java.util.Objects;

/**
 * Options for validating the time based claims ({@code exp}, {@code nbf}, {@code iat}) of a JWT.
 *
 * @param allowedClockSkew      how much the clocks of issuer and validator may differ
 * @param requireExpirationTime whether a JWT without an {@code exp} claim is rejected
 */
public record JwtTimeValidation(Duration allowedClockSkew, boolean requireExpirationTime)
{
    /**
     * No clock skew and {@code exp} optional; the behavior of
     * {@link JwtValidator#validateJwt(String, String, String, java.util.Set)}.
     */
    public static final JwtTimeValidation DEFAULT = new JwtTimeValidation(Duration.ZERO, false);

    public JwtTimeValidation
    {
        Objects.requireNonNull(allowedClockSkew, "allowedClockSkew");

        if (allowedClockSkew.isNegative())
        {
            throw new IllegalArgumentException("allowedClockSkew must not be negative");
        }
    }
}
