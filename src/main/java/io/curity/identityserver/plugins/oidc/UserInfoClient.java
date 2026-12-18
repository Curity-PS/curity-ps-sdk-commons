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

import io.curity.identityserver.plugins.oauth.OAuthEndpointException;
import io.curity.identityserver.plugins.oauth.OAuthHttp;
import se.curity.identityserver.sdk.service.HttpClient;
import se.curity.identityserver.sdk.service.Json;

import java.net.URI;
import java.util.Map;

/**
 * A client for an OpenID Connect userinfo endpoint. Only JSON responses are supported, not signed or encrypted ones.
 */
public final class UserInfoClient
{
    private final URI _userInfoEndpoint;
    private final HttpClient _httpClient;
    private final Json _json;

    /**
     * @param userInfoEndpoint the userinfo endpoint
     * @param httpClient       the HTTP client to use
     * @param json             the JSON service
     */
    public UserInfoClient(URI userInfoEndpoint, HttpClient httpClient, Json json)
    {
        _userInfoEndpoint = userInfoEndpoint;
        _httpClient = httpClient;
        _json = json;
    }

    /**
     * Create a client using the userinfo endpoint and HTTP client of a discovered provider.
     *
     * @param discovery the managed object holding the provider metadata
     * @param json      the JSON service
     * @return a new client
     */
    public static UserInfoClient fromDiscovery(OpenIdDiscoveryManagedObject<?> discovery, Json json)
    {
        return new UserInfoClient(discovery.getUserInfoEndpoint(), discovery.getHttpClient(), json);
    }

    /**
     * Fetch the claims of the user that the access token was issued for.
     *
     * @param accessToken the access token
     * @return the claims, always including {@code sub}
     * @throws OAuthEndpointException when the endpoint returns an error, or a response without a {@code sub} claim
     */
    public Map<String, Object> fetchClaims(String accessToken)
    {
        OAuthHttp.JsonResponse response = OAuthHttp.getWithBearerToken(_httpClient, _userInfoEndpoint, accessToken,
                _json);

        if (response.statusCode() != 200)
        {
            throw response.toException("Userinfo request failed");
        }

        if (!(response.body().get("sub") instanceof String))
        {
            throw response.toException("Userinfo response did not contain a sub claim");
        }

        return response.body();
    }
}
