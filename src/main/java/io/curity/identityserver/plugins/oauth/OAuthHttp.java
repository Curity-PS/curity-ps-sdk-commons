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

import io.curity.identityserver.plugins.utils.NullUtils;
import se.curity.identityserver.sdk.Nullable;
import se.curity.identityserver.sdk.http.HttpRequest;
import se.curity.identityserver.sdk.http.HttpResponse;
import se.curity.identityserver.sdk.service.HttpClient;
import se.curity.identityserver.sdk.service.Json;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Helpers for calling OAuth endpoints that take form-encoded requests and return JSON.
 */
public final class OAuthHttp
{
    private OAuthHttp()
    {
    }

    /**
     * A response from an OAuth endpoint.
     *
     * @param statusCode the HTTP status code
     * @param body       the parsed JSON body, or an empty map if the body was empty or not a JSON object
     * @param rawBody    the raw response body
     */
    public record JsonResponse(int statusCode, Map<String, Object> body, String rawBody)
    {
        /**
         * @return the {@code error} member of the body, or null if absent
         */
        @Nullable
        public String error()
        {
            return NullUtils.optionalValueOfType(String.class, body.get("error"));
        }

        /**
         * @return the {@code error_description} member of the body, or null if absent
         */
        @Nullable
        public String errorDescription()
        {
            return NullUtils.optionalValueOfType(String.class, body.get("error_description"));
        }

        /**
         * Create an exception describing this response.
         *
         * @param message what failed
         * @return the exception
         */
        public OAuthEndpointException toException(String message)
        {
            return new OAuthEndpointException(message, statusCode, error(), errorDescription());
        }

        @Override
        public String toString()
        {
            // The body may contain tokens or personal data, which must not end up in logs
            return "JsonResponse[statusCode=" + statusCode + ", error=" + error() + "]";
        }
    }

    /**
     * POST form parameters to an endpoint, authenticating the client.
     *
     * @param httpClient     the HTTP client to use
     * @param endpoint       the endpoint
     * @param authentication how to authenticate the client
     * @param parameters     request parameters
     * @param json           the JSON service used to parse the response
     * @return the response
     */
    public static JsonResponse postForm(HttpClient httpClient,
                                        URI endpoint,
                                        ClientAuthentication authentication,
                                        Map<String, String> parameters,
                                        Json json)
    {
        Map<String, String> body = new LinkedHashMap<>(parameters);
        body.putAll(authentication.formParameters());

        HttpRequest.Builder builder = httpClient.request(endpoint)
                .contentType("application/x-www-form-urlencoded")
                .accept("application/json")
                .body(HttpRequest.createFormUrlEncodedBodyProcessor(body));
        authentication.headers().forEach(builder::header);

        return toJsonResponse(builder.post().response(), json);
    }

    /**
     * GET a JSON resource with a bearer token.
     *
     * @param httpClient  the HTTP client to use
     * @param endpoint    the endpoint
     * @param accessToken the access token
     * @param json        the JSON service used to parse the response
     * @return the response
     */
    public static JsonResponse getWithBearerToken(HttpClient httpClient,
                                                  URI endpoint,
                                                  String accessToken,
                                                  Json json)
    {
        HttpResponse response = httpClient.request(endpoint)
                .accept("application/json")
                .header("Authorization", "Bearer " + accessToken)
                .get()
                .response();

        return toJsonResponse(response, json);
    }

    private static JsonResponse toJsonResponse(HttpResponse response, Json json)
    {
        String rawBody = NullUtils.valueOrDefault(response.body(HttpResponse.asString()), "");

        return new JsonResponse(response.statusCode(), parseLeniently(rawBody, json), rawBody);
    }

    private static Map<String, Object> parseLeniently(String rawBody, Json json)
    {
        if (rawBody.isBlank() || !rawBody.stripLeading().startsWith("{"))
        {
            return Map.of();
        }

        try
        {
            return json.fromJson(rawBody);
        }
        catch (Exception e)
        {
            return Map.of();
        }
    }
}
