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

import se.curity.identityserver.sdk.Nullable;
import se.curity.identityserver.sdk.errors.OAuthError;

/**
 * Thrown by {@link AbstractCibaProxyHandler} subclasses to reject a backchannel authentication request before it is
 * sent upstream, e.g. because the {@code login_hint} has the wrong format.
 */
public final class BackchannelRequestRejectedException extends RuntimeException
{
    private final String _error;
    @Nullable
    private final String _errorDescription;

    /**
     * @param error            the OAuth error to return to the client
     * @param errorDescription a description of the error, returned to the client
     */
    public BackchannelRequestRejectedException(OAuthError error, @Nullable String errorDescription)
    {
        this(error.toString(), errorDescription);
    }

    /**
     * @param error            the OAuth error code to return to the client
     * @param errorDescription a description of the error, returned to the client
     */
    public BackchannelRequestRejectedException(String error, @Nullable String errorDescription)
    {
        super(error + ": " + errorDescription);
        _error = error;
        _errorDescription = errorDescription;
    }

    /**
     * @return the OAuth error code
     */
    public String getError()
    {
        return _error;
    }

    /**
     * @return the error description, or null
     */
    @Nullable
    public String getErrorDescription()
    {
        return _errorDescription;
    }
}
