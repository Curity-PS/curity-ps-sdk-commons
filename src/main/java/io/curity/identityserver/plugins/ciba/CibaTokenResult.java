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

package io.curity.identityserver.plugins.ciba;

import io.curity.identityserver.plugins.oauth.TokenResponseAttributes;
import se.curity.identityserver.sdk.Nullable;

/**
 * The outcome of polling an upstream token endpoint with the CIBA grant.
 * <p>
 * Some providers return useful data in the {@code error_description} of pending responses (for example a
 * binding message or QR code data), so it is kept on every non-successful result.
 * <p>
 * More result types may be added in later versions. Code that switches over the result must handle unknown types,
 * e.g. with a {@code default} branch.
 */
public interface CibaTokenResult
{
    /**
     * The user has not yet completed the authentication ({@code authorization_pending}).
     *
     * @param errorDescription the {@code error_description} of the response, if any
     */
    record Pending(@Nullable String errorDescription) implements CibaTokenResult
    {
    }

    /**
     * The client is polling too fast ({@code slow_down}); the interval must be increased by at least 5 seconds.
     *
     * @param errorDescription the {@code error_description} of the response, if any
     */
    record SlowDown(@Nullable String errorDescription) implements CibaTokenResult
    {
    }

    /**
     * The user denied the request ({@code access_denied}).
     *
     * @param errorDescription the {@code error_description} of the response, if any
     */
    record Denied(@Nullable String errorDescription) implements CibaTokenResult
    {
    }

    /**
     * The request expired ({@code expired_token}).
     *
     * @param errorDescription the {@code error_description} of the response, if any
     */
    record Expired(@Nullable String errorDescription) implements CibaTokenResult
    {
    }

    /**
     * Any other error response, such as {@code invalid_grant}, {@code invalid_client} or a server error.
     *
     * @param statusCode       the HTTP status code
     * @param error            the OAuth {@code error}, or null if the response had none
     * @param errorDescription the {@code error_description} of the response, if any
     */
    record Failed(int statusCode, @Nullable String error, @Nullable String errorDescription)
            implements CibaTokenResult
    {
    }

    /**
     * The user completed the authentication and tokens were issued.
     *
     * @param tokens the token response
     */
    record Success(TokenResponseAttributes tokens) implements CibaTokenResult
    {
        @Override
        public String toString()
        {
            // The tokens must not end up in logs
            return "Success[tokens=<redacted>]";
        }
    }
}
