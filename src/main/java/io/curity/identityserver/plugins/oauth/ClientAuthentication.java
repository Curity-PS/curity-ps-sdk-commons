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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

/**
 * How an OAuth client authenticates to an authorization server endpoint (token, backchannel authentication, etc.).
 * <p>
 * Implementations contribute HTTP headers and/or form parameters to the request. Implement this interface for other
 * methods, such as {@code private_key_jwt}.
 */
public interface ClientAuthentication
{
    /**
     * @return the client ID
     */
    String clientId();

    /**
     * @return headers to add to the request, e.g. an {@code Authorization} header
     */
    Map<String, String> headers();

    /**
     * @return form parameters to add to the request body, e.g. {@code client_id} and {@code client_secret}
     */
    Map<String, String> formParameters();

    /**
     * Create {@code client_secret_basic} authentication.
     *
     * @param clientId     the client ID
     * @param clientSecret the client secret
     * @return client authentication
     */
    static ClientAuthentication clientSecretBasic(String clientId, String clientSecret)
    {
        return new ClientSecretBasic(clientId, clientSecret);
    }

    /**
     * Create {@code client_secret_post} authentication.
     *
     * @param clientId     the client ID
     * @param clientSecret the client secret
     * @return client authentication
     */
    static ClientAuthentication clientSecretPost(String clientId, String clientSecret)
    {
        return new ClientSecretPost(clientId, clientSecret);
    }

    /**
     * HTTP Basic authentication, where client ID and secret are form-URL-encoded before being base64 encoded, as
     * required by RFC 6749 section 2.3.1.
     *
     * @param clientId     the client ID
     * @param clientSecret the client secret
     */
    record ClientSecretBasic(String clientId, String clientSecret) implements ClientAuthentication
    {
        public ClientSecretBasic
        {
            Objects.requireNonNull(clientId, "clientId");
            Objects.requireNonNull(clientSecret, "clientSecret");
        }

        @Override
        public Map<String, String> headers()
        {
            String credentials = encode(clientId) + ":" + encode(clientSecret);
            String encoded = Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));

            return Map.of("Authorization", "Basic " + encoded);
        }

        @Override
        public Map<String, String> formParameters()
        {
            return Map.of();
        }

        @Override
        public String toString()
        {
            return "ClientSecretBasic[clientId=" + clientId + "]";
        }

        private static String encode(String value)
        {
            return URLEncoder.encode(value, StandardCharsets.UTF_8);
        }
    }

    /**
     * Client credentials sent as {@code client_id} and {@code client_secret} form parameters.
     *
     * @param clientId     the client ID
     * @param clientSecret the client secret
     */
    record ClientSecretPost(String clientId, String clientSecret) implements ClientAuthentication
    {
        public ClientSecretPost
        {
            Objects.requireNonNull(clientId, "clientId");
            Objects.requireNonNull(clientSecret, "clientSecret");
        }

        @Override
        public Map<String, String> headers()
        {
            return Map.of();
        }

        @Override
        public Map<String, String> formParameters()
        {
            return Map.of("client_id", clientId, "client_secret", clientSecret);
        }

        @Override
        public String toString()
        {
            return "ClientSecretPost[clientId=" + clientId + "]";
        }
    }
}
