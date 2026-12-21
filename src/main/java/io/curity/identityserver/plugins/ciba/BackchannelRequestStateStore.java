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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.curity.identityserver.sdk.Nullable;
import se.curity.identityserver.sdk.attribute.Attribute;
import se.curity.identityserver.sdk.service.Json;
import se.curity.identityserver.sdk.service.SessionManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Persists {@link BackchannelRequestState} in the {@link SessionManager} available to backchannel authenticators,
 * keyed by the Curity {@code auth_req_id}.
 * <p>
 * The state is stored as a single JSON string attribute, so it survives session serialization.
 */
public final class BackchannelRequestStateStore
{
    private static final Logger _logger = LoggerFactory.getLogger(BackchannelRequestStateStore.class);
    private static final Pattern VALID_NAMESPACE = Pattern.compile("[A-Za-z0-9_-]+");

    private static final String UPSTREAM_REQUEST_ID = "upstreamRequestId";
    private static final String EXPIRES_AT = "expiresAt";
    private static final String POLL_INTERVAL = "pollIntervalMillis";
    private static final String NEXT_POLL_AT = "nextPollAt";
    private static final String RESPONSE_ATTRIBUTES = "responseAttributes";
    private static final String DATA = "data";

    private final SessionManager _sessionManager;
    private final Json _json;
    private final String _namespace;

    /**
     * @param sessionManager the session manager of the backchannel authenticator
     * @param json           the JSON service
     * @param namespace      prefix for the session keys; letters, digits, {@code _} and {@code -} only
     */
    public BackchannelRequestStateStore(SessionManager sessionManager, Json json, String namespace)
    {
        if (!VALID_NAMESPACE.matcher(namespace).matches())
        {
            throw new IllegalArgumentException("Namespace may only contain letters, digits, '_' and '-'");
        }

        _sessionManager = sessionManager;
        _json = json;
        _namespace = namespace;
    }

    /**
     * Store the state of a request, replacing any previous state.
     *
     * @param authReqId the Curity {@code auth_req_id}
     * @param state     the state
     */
    public void save(String authReqId, BackchannelRequestState state)
    {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(UPSTREAM_REQUEST_ID, state.upstreamRequestId());
        map.put(EXPIRES_AT, state.expiresAt().toEpochMilli());
        map.put(POLL_INTERVAL, state.pollInterval().toMillis());
        map.put(NEXT_POLL_AT, state.nextPollAt().toEpochMilli());
        map.put(RESPONSE_ATTRIBUTES, state.responseAttributes());
        map.put(DATA, state.data());

        String key = keyFor(authReqId);
        _sessionManager.remove(key);
        _sessionManager.put(Attribute.of(key, _json.toJson(map)));
    }

    /**
     * Load the state of a request.
     *
     * @param authReqId the Curity {@code auth_req_id}
     * @return the state, or null if there is none or it could not be read
     */
    @Nullable
    public BackchannelRequestState load(String authReqId)
    {
        @Nullable Attribute attribute = _sessionManager.get(keyFor(authReqId));

        if (attribute == null)
        {
            return null;
        }

        try
        {
            Map<String, Object> map = _json.fromJson(attribute.getValueOfType(String.class));

            return new BackchannelRequestState(
                    (String) map.get(UPSTREAM_REQUEST_ID),
                    Instant.ofEpochMilli(((Number) map.get(EXPIRES_AT)).longValue()),
                    Duration.ofMillis(((Number) map.get(POLL_INTERVAL)).longValue()),
                    Instant.ofEpochMilli(((Number) map.get(NEXT_POLL_AT)).longValue()),
                    stringMap(map.get(RESPONSE_ATTRIBUTES)),
                    stringMap(map.get(DATA)));
        }
        catch (Exception e)
        {
            _logger.warn("Could not read stored backchannel request state, discarding it: {}", e.getMessage());
            remove(authReqId);
            return null;
        }
    }

    /**
     * Remove the state of a request.
     *
     * @param authReqId the Curity {@code auth_req_id}
     */
    public void remove(String authReqId)
    {
        _sessionManager.remove(keyFor(authReqId));
    }

    private String keyFor(String authReqId)
    {
        // base64url keeps the key unique and limited to characters that are safe in attribute names
        return _namespace + "_" + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(authReqId.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> stringMap(@Nullable Object value)
    {
        Map<String, String> result = new LinkedHashMap<>();

        if (value instanceof Map<?, ?> map)
        {
            map.forEach((k, v) -> {
                if (k != null && v != null)
                {
                    result.put(k.toString(), v.toString());
                }
            });
        }

        return result;
    }
}
