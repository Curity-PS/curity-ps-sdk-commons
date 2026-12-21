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

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The state a backchannel authenticator keeps between starting an upstream request and receiving its result.
 * <p>
 * Instances are immutable; the {@code with...} methods return updated copies. Persist them with a
 * {@link BackchannelRequestStateStore}.
 *
 * @param upstreamRequestId  the identifier of the request at the upstream service, e.g. its {@code auth_req_id}
 * @param expiresAt          when the upstream request expires
 * @param pollInterval       the minimum time between polls of the upstream service
 * @param nextPollAt         the earliest time the upstream service may be polled again
 * @param responseAttributes attributes to return to the client while the request is pending
 * @param data               additional plugin specific data
 */
public record BackchannelRequestState(String upstreamRequestId,
                                      Instant expiresAt,
                                      Duration pollInterval,
                                      Instant nextPollAt,
                                      Map<String, String> responseAttributes,
                                      Map<String, String> data)
{
    /**
     * Added to the poll interval when the upstream service asks the client to slow down (RFC 8628 / CIBA).
     */
    public static final Duration SLOW_DOWN_INCREMENT = Duration.ofSeconds(5);

    public BackchannelRequestState
    {
        Objects.requireNonNull(upstreamRequestId, "upstreamRequestId");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(pollInterval, "pollInterval");
        Objects.requireNonNull(nextPollAt, "nextPollAt");
        responseAttributes = Map.copyOf(responseAttributes);
        data = Map.copyOf(data);
    }

    /**
     * Create the state for a newly started upstream request, which may be polled immediately.
     *
     * @param upstreamRequestId the identifier of the request at the upstream service
     * @param now               the current time
     * @param lifetime          the lifetime of the upstream request
     * @param pollInterval      the minimum time between polls
     * @return the new state
     */
    public static BackchannelRequestState started(String upstreamRequestId,
                                                  Instant now,
                                                  Duration lifetime,
                                                  Duration pollInterval)
    {
        return new BackchannelRequestState(upstreamRequestId, now.plus(lifetime), pollInterval, now, Map.of(),
                Map.of());
    }

    /**
     * @param now the current time
     * @return true if the upstream request has expired
     */
    public boolean isExpired(Instant now)
    {
        return !now.isBefore(expiresAt);
    }

    /**
     * @param now the current time
     * @return true if the poll interval has passed since the last poll
     */
    public boolean isPollDue(Instant now)
    {
        return !now.isBefore(nextPollAt);
    }

    /**
     * @param now the time of the poll
     * @return a copy of this state where the next poll is due one interval after {@code now}
     */
    public BackchannelRequestState polledAt(Instant now)
    {
        return new BackchannelRequestState(upstreamRequestId, expiresAt, pollInterval, now.plus(pollInterval),
                responseAttributes, data);
    }

    /**
     * @param now the time of the poll
     * @return a copy of this state with the poll interval increased by {@link #SLOW_DOWN_INCREMENT}, and the next
     * poll due one (new) interval after {@code now}
     */
    public BackchannelRequestState slowedDownAt(Instant now)
    {
        Duration newInterval = pollInterval.plus(SLOW_DOWN_INCREMENT);

        return new BackchannelRequestState(upstreamRequestId, expiresAt, newInterval, now.plus(newInterval),
                responseAttributes, data);
    }

    /**
     * @param newResponseAttributes the attributes to return to the client while the request is pending
     * @return a copy of this state with the given response attributes
     */
    public BackchannelRequestState withResponseAttributes(Map<String, String> newResponseAttributes)
    {
        return new BackchannelRequestState(upstreamRequestId, expiresAt, pollInterval, nextPollAt,
                newResponseAttributes, data);
    }

    /**
     * @param key   the key
     * @param value the value
     * @return a copy of this state with the given data entry added or replaced
     */
    public BackchannelRequestState withData(String key, String value)
    {
        Map<String, String> newData = new HashMap<>(data);
        newData.put(key, value);

        return new BackchannelRequestState(upstreamRequestId, expiresAt, pollInterval, nextPollAt,
                responseAttributes, newData);
    }

    /**
     * @param key the key
     * @return the data value, or null if absent
     */
    @Nullable
    public String getData(String key)
    {
        return data.get(key);
    }
}
