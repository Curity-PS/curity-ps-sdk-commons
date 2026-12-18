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

package io.curity.identityserver.plugins.oauth;

import se.curity.identityserver.sdk.Nullable;

/**
 * Thrown when an OAuth or OpenID Connect endpoint returns an unexpected or error response.
 */
public final class OAuthEndpointException extends RuntimeException
{
    private final int _statusCode;
    @Nullable
    private final String _error;
    @Nullable
    private final String _errorDescription;

    /**
     * @param message          a message describing what failed
     * @param statusCode       the HTTP status code of the response
     * @param error            the OAuth {@code error} of the response, if any
     * @param errorDescription the OAuth {@code error_description} of the response, if any
     */
    public OAuthEndpointException(String message, int statusCode, @Nullable String error,
                                  @Nullable String errorDescription)
    {
        super(message + " (status = " + statusCode + ", error = " + error + ")");
        _statusCode = statusCode;
        _error = error;
        _errorDescription = errorDescription;
    }

    /**
     * @return the HTTP status code of the response
     */
    public int getStatusCode()
    {
        return _statusCode;
    }

    /**
     * @return the OAuth {@code error} of the response, or null if the response did not contain one
     */
    @Nullable
    public String getError()
    {
        return _error;
    }

    /**
     * @return the OAuth {@code error_description} of the response, or null if the response did not contain one
     */
    @Nullable
    public String getErrorDescription()
    {
        return _errorDescription;
    }
}
