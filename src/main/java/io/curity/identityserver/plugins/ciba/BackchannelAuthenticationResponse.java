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

import java.util.Map;
import java.util.Objects;

/**
 * A successful response from an upstream CIBA backchannel authentication endpoint.
 *
 * @param authReqId the upstream {@code auth_req_id}
 * @param expiresIn the lifetime of the request in seconds
 * @param interval  the minimum polling interval in seconds, or null if the server did not specify one
 * @param body      the full response body, for provider-specific members
 */
public record BackchannelAuthenticationResponse(String authReqId,
                                                long expiresIn,
                                                @Nullable Integer interval,
                                                Map<String, Object> body)
{
    public BackchannelAuthenticationResponse
    {
        Objects.requireNonNull(authReqId, "authReqId");
        body = Map.copyOf(body);
    }
}
