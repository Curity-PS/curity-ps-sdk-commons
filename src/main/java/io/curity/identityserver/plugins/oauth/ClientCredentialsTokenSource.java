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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.curity.identityserver.sdk.Nullable;
import se.curity.identityserver.sdk.service.HttpClient;
import se.curity.identityserver.sdk.service.Json;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Obtains access tokens with the client credentials grant and caches them until shortly before they expire.
 * <p>
 * Instances are thread safe and meant to be long-lived, e.g. held by a plugin's managed object, so that tokens are
 * shared between requests.
 */
public final class ClientCredentialsTokenSource
{
    /**
     * How long before expiry a cached token is replaced, unless configured otherwise.
     */
    public static final Duration DEFAULT_REFRESH_MARGIN = Duration.ofSeconds(30);

    /**
     * Lifetime assumed for tokens when the token response has no {@code expires_in}.
     */
    public static final Duration DEFAULT_LIFETIME = Duration.ofMinutes(5);

    private static final Logger _logger = LoggerFactory.getLogger(ClientCredentialsTokenSource.class);

    private final URI _tokenEndpoint;
    private final ClientAuthentication _clientAuthentication;
    @Nullable
    private final String _scope;
    private final HttpClient _httpClient;
    private final Json _json;
    private final Clock _clock;
    private final Duration _refreshMargin;

    @Nullable
    private String _accessToken;
    private Instant _refreshAt = Instant.MIN;

    /**
     * @param tokenEndpoint        the token endpoint
     * @param clientAuthentication how to authenticate the client
     * @param scope                space separated scopes to request, or null to request the client's default
     * @param httpClient           the HTTP client to use
     * @param json                 the JSON service
     */
    public ClientCredentialsTokenSource(URI tokenEndpoint,
                                        ClientAuthentication clientAuthentication,
                                        @Nullable String scope,
                                        HttpClient httpClient,
                                        Json json)
    {
        this(tokenEndpoint, clientAuthentication, scope, httpClient, json, Clock.systemUTC(),
                DEFAULT_REFRESH_MARGIN);
    }

    /**
     * @param tokenEndpoint        the token endpoint
     * @param clientAuthentication how to authenticate the client
     * @param scope                space separated scopes to request, or null to request the client's default
     * @param httpClient           the HTTP client to use
     * @param json                 the JSON service
     * @param clock                the clock used to decide when tokens expire
     * @param refreshMargin        how long before expiry a cached token is replaced
     */
    public ClientCredentialsTokenSource(URI tokenEndpoint,
                                        ClientAuthentication clientAuthentication,
                                        @Nullable String scope,
                                        HttpClient httpClient,
                                        Json json,
                                        Clock clock,
                                        Duration refreshMargin)
    {
        _tokenEndpoint = tokenEndpoint;
        _clientAuthentication = clientAuthentication;
        _scope = scope;
        _httpClient = httpClient;
        _json = json;
        _clock = clock;
        _refreshMargin = refreshMargin;
    }

    /**
     * Get a valid access token, requesting a new one if there is no cached token or it is about to expire.
     *
     * @return an access token
     * @throws OAuthEndpointException when the token endpoint does not issue a token
     */
    public synchronized String getAccessToken()
    {
        Instant now = _clock.instant();

        if (_accessToken != null && now.isBefore(_refreshAt))
        {
            return _accessToken;
        }

        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("grant_type", "client_credentials");

        if (_scope != null && !_scope.isBlank())
        {
            parameters.put("scope", _scope);
        }

        OAuthHttp.JsonResponse response = OAuthHttp.postForm(_httpClient, _tokenEndpoint, _clientAuthentication,
                parameters, _json);

        if (response.statusCode() != 200 || !(response.body().get("access_token") instanceof String accessToken))
        {
            _accessToken = null;
            throw response.toException("Client credentials token request failed");
        }

        Duration lifetime = lifetimeOf(response.body().get("expires_in"));

        // A token that lives shorter than the refresh margin is returned but not reused
        Duration cacheFor = lifetime.compareTo(_refreshMargin) > 0 ? lifetime.minus(_refreshMargin) : Duration.ZERO;

        _accessToken = accessToken;
        _refreshAt = now.plus(cacheFor);

        _logger.debug("Obtained client credentials token from {}, valid for {}", _tokenEndpoint, lifetime);

        return accessToken;
    }

    private static Duration lifetimeOf(@Nullable Object expiresIn)
    {
        if (expiresIn instanceof Number number)
        {
            return Duration.ofSeconds(number.longValue());
        }

        if (expiresIn instanceof String string)
        {
            try
            {
                return Duration.ofSeconds(Long.parseLong(string.trim()));
            }
            catch (NumberFormatException e)
            {
                _logger.debug("Ignoring invalid expires_in in token response");
            }
        }

        return DEFAULT_LIFETIME;
    }

    /**
     * Drop the cached token, e.g. after an API rejected it with status 401.
     */
    public synchronized void invalidate()
    {
        _accessToken = null;
        _refreshAt = Instant.MIN;
    }
}
