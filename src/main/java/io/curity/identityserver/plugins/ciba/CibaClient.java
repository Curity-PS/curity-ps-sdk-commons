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

import io.curity.identityserver.plugins.oauth.ClientAuthentication;
import io.curity.identityserver.plugins.oauth.OAuthEndpointException;
import io.curity.identityserver.plugins.oauth.OAuthHttp;
import io.curity.identityserver.plugins.oauth.TokenResponseAttributes;
import io.curity.identityserver.plugins.oidc.OpenIdDiscoveryManagedObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.curity.identityserver.sdk.Nullable;
import se.curity.identityserver.sdk.service.HttpClient;
import se.curity.identityserver.sdk.service.Json;

import java.net.URI;
import java.util.Map;

/**
 * A client for an upstream OpenID Connect CIBA provider, using the poll delivery mode.
 * <p>
 * Use {@link #startAuthentication(Map)} to call the backchannel authentication endpoint, then
 * {@link #pollToken(String)} until the result is no longer pending.
 */
public final class CibaClient
{
    public static final String GRANT_TYPE_CIBA = "urn:openid:params:grant-type:ciba";

    private static final Logger _logger = LoggerFactory.getLogger(CibaClient.class);

    private final URI _backchannelAuthenticationEndpoint;
    private final URI _tokenEndpoint;
    private final ClientAuthentication _clientAuthentication;
    private final HttpClient _httpClient;
    private final Json _json;

    /**
     * @param backchannelAuthenticationEndpoint the upstream backchannel authentication endpoint
     * @param tokenEndpoint                     the upstream token endpoint
     * @param clientAuthentication              how to authenticate to the upstream provider
     * @param httpClient                        the HTTP client to use
     * @param json                              the JSON service
     */
    public CibaClient(URI backchannelAuthenticationEndpoint,
                      URI tokenEndpoint,
                      ClientAuthentication clientAuthentication,
                      HttpClient httpClient,
                      Json json)
    {
        _backchannelAuthenticationEndpoint = backchannelAuthenticationEndpoint;
        _tokenEndpoint = tokenEndpoint;
        _clientAuthentication = clientAuthentication;
        _httpClient = httpClient;
        _json = json;
    }

    /**
     * Create a client using the endpoints and HTTP client of a discovered provider.
     *
     * @param discovery            the managed object holding the provider metadata
     * @param clientAuthentication how to authenticate to the upstream provider
     * @param json                 the JSON service
     * @return a new client
     */
    public static CibaClient fromDiscovery(OpenIdDiscoveryManagedObject<?> discovery,
                                           ClientAuthentication clientAuthentication,
                                           Json json)
    {
        return new CibaClient(discovery.getBackChannelAuthenticationEndpoint(), discovery.getTokenEndpoint(),
                clientAuthentication, discovery.getHttpClient(), json);
    }

    /**
     * @return the client ID used towards the upstream provider
     */
    public String getClientId()
    {
        return _clientAuthentication.clientId();
    }

    /**
     * Start a backchannel authentication request.
     *
     * @param parameters the request parameters, such as {@code scope}, {@code login_hint}, {@code acr_values} and
     *                   {@code binding_message}
     * @return the response
     * @throws OAuthEndpointException when the endpoint returns an error or an invalid response
     */
    public BackchannelAuthenticationResponse startAuthentication(Map<String, String> parameters)
    {
        OAuthHttp.JsonResponse response = OAuthHttp.postForm(_httpClient, _backchannelAuthenticationEndpoint,
                _clientAuthentication, parameters, _json);

        if (response.statusCode() != 200)
        {
            _logger.info("Backchannel authentication request was rejected: status = {}, error = {}",
                    response.statusCode(), response.error());
            throw response.toException("Backchannel authentication request failed");
        }

        Map<String, Object> body = response.body();

        if (!(body.get("auth_req_id") instanceof String authReqId) || authReqId.isBlank())
        {
            throw response.toException("Backchannel authentication response is missing auth_req_id");
        }

        if (!(body.get("expires_in") instanceof Number expiresIn))
        {
            throw response.toException("Backchannel authentication response is missing expires_in");
        }

        // Round fractional intervals up, so that the server's minimum is respected
        @Nullable Integer interval = body.get("interval") instanceof Number number
                ? (int) Math.ceil(number.doubleValue())
                : null;

        return new BackchannelAuthenticationResponse(authReqId, expiresIn.longValue(), interval, body);
    }

    /**
     * Poll the token endpoint for the result of a backchannel authentication request.
     *
     * @param authReqId the upstream {@code auth_req_id}
     * @return the result of the poll
     */
    public CibaTokenResult pollToken(String authReqId)
    {
        OAuthHttp.JsonResponse response = OAuthHttp.postForm(_httpClient, _tokenEndpoint, _clientAuthentication,
                Map.of("grant_type", GRANT_TYPE_CIBA, "auth_req_id", authReqId), _json);

        if (response.statusCode() == 200)
        {
            if (response.body().get("access_token") instanceof String)
            {
                return new CibaTokenResult.Success(TokenResponseAttributes.fromMap(response.body()));
            }

            _logger.warn("Token response did not contain an access token");
            return new CibaTokenResult.Failed(200, null, "Token response did not contain an access token");
        }

        @Nullable String error = response.error();
        @Nullable String errorDescription = response.errorDescription();

        if (error == null)
        {
            _logger.warn("Unexpected response from token endpoint: status = {}", response.statusCode());
            return new CibaTokenResult.Failed(response.statusCode(), null, null);
        }

        return switch (error)
        {
            case "authorization_pending" -> new CibaTokenResult.Pending(errorDescription);
            case "slow_down" -> new CibaTokenResult.SlowDown(errorDescription);
            case "access_denied" -> new CibaTokenResult.Denied(errorDescription);
            case "expired_token" -> new CibaTokenResult.Expired(errorDescription);
            default ->
            {
                _logger.info("Token endpoint returned error: status = {}, error = {}", response.statusCode(),
                        error);
                yield new CibaTokenResult.Failed(response.statusCode(), error, errorDescription);
            }
        };
    }
}
