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

import io.curity.identityserver.plugins.attributes.ValidatedJwtAttributes;
import io.curity.identityserver.plugins.oauth.OAuthEndpointException;
import io.curity.identityserver.plugins.oauth.TokenResponseAttributes;
import io.curity.identityserver.plugins.oidc.IdTokenVerifier;
import io.curity.identityserver.plugins.oidc.UserInfoClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;
import se.curity.identityserver.sdk.Nullable;
import se.curity.identityserver.sdk.attribute.Attribute;
import se.curity.identityserver.sdk.attribute.Attributes;
import se.curity.identityserver.sdk.attribute.AuthenticationAttributes;
import se.curity.identityserver.sdk.attribute.ContextAttributes;
import se.curity.identityserver.sdk.attribute.SubjectAttributes;
import se.curity.identityserver.sdk.authentication.BackchannelAuthenticationHandler;
import se.curity.identityserver.sdk.authentication.BackchannelAuthenticationRequest;
import se.curity.identityserver.sdk.authentication.BackchannelAuthenticationResult;
import se.curity.identityserver.sdk.authentication.BackchannelAuthenticatorState;
import se.curity.identityserver.sdk.authentication.BackchannelStartAuthenticationResult;
import se.curity.identityserver.sdk.errors.OAuthError;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Base class for backchannel authenticators that delegate to an upstream OpenID Connect CIBA provider (poll mode).
 * <p>
 * The handler
 * <ol>
 *     <li>builds the upstream request with {@link #createUpstreamRequestParameters}, which may reject the request
 *     by throwing {@link BackchannelRequestRejectedException};</li>
 *     <li>sends it to the upstream backchannel authentication endpoint and stores the upstream {@code auth_req_id};</li>
 *     <li>optionally polls once right away (see {@link #pollOnStart()}), so that data the provider only returns in
 *     pending token responses can be returned to the client in the backchannel authentication response;</li>
 *     <li>polls the upstream token endpoint when Curity checks the status, at most once per upstream interval;</li>
 *     <li>on success verifies the ID token, fetches userinfo and builds the authentication attributes with
 *     {@link #createAuthenticationAttributes}.</li>
 * </ol>
 * While the request is pending, {@link #createPendingResponseAttributes} decides which attributes are returned to
 * the client, e.g. a binding message or QR code data taken from the upstream {@code error_description}.
 * <p>
 * By default the subject is the upstream {@code sub}. All other claims become subject attributes, except token and
 * authentication related claims (see {@link #contextClaimNames()}), which become context attributes named with the
 * prefix {@link #UPSTREAM_CONTEXT_PREFIX}, so that they do not collide with the context attributes of this server
 * (such as {@code acr}, {@code sid} and {@code auth_time}).
 * <p>
 * Upstream errors that indicate a temporary problem (network errors, HTTP 5xx and {@code temporarily_unavailable})
 * while polling do not fail the request; it stays pending until it succeeds, fails or expires.
 * <p>
 * The handler assumes that the server does not check the status of the same request concurrently. If it did, two
 * checks could poll the upstream provider at the same time, and the one that loses the race would see the upstream
 * request as already redeemed.
 */
public abstract class AbstractCibaProxyHandler implements BackchannelAuthenticationHandler
{
    /**
     * The poll interval used when the upstream provider does not return one (CIBA core section 7.3).
     */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(5);

    /**
     * Claims that describe the token or the authentication event rather than the user.
     */
    public static final Set<String> DEFAULT_CONTEXT_CLAIM_NAMES = Set.of("iss", "aud", "exp", "iat", "nbf", "jti",
            "azp", "nonce", "at_hash", "c_hash", "s_hash", "sid", "auth_time", "acr", "amr");

    /**
     * Prefix for the names of context attributes created from upstream claims, e.g. {@code upstream_acr}.
     */
    public static final String UPSTREAM_CONTEXT_PREFIX = "upstream_";

    /**
     * Upstream backchannel authentication errors that are passed on to the client. Anything else becomes
     * {@code server_error}, since it most likely indicates a configuration problem in this server.
     */
    public static final Set<String> CLIENT_ERRORS_TO_PASS_ON = Set.of(
            OAuthError.invalid_request.name(),
            OAuthError.access_denied.name(),
            OAuthError.unknown_user_id.name(),
            OAuthError.expired_login_hint_token.name(),
            OAuthError.missing_user_code.name(),
            OAuthError.invalid_user_code.name(),
            OAuthError.invalid_binding_message.name());

    private static final Logger _logger = LoggerFactory.getLogger(AbstractCibaProxyHandler.class);
    private static final Marker MASK = MarkerFactory.getMarker("MASK");

    private final CibaClient _cibaClient;
    @Nullable
    private final IdTokenVerifier _idTokenVerifier;
    @Nullable
    private final UserInfoClient _userInfoClient;
    private final BackchannelRequestStateStore _stateStore;
    private final Clock _clock;

    /**
     * @param cibaClient      client for the upstream provider
     * @param idTokenVerifier verifier for upstream ID tokens, or null to not use the ID token
     * @param userInfoClient  client for the upstream userinfo endpoint, or null to not call it
     * @param stateStore      where to keep state between calls
     * @param clock           the clock
     * @throws IllegalArgumentException if both {@code idTokenVerifier} and {@code userInfoClient} are null
     */
    protected AbstractCibaProxyHandler(CibaClient cibaClient,
                                       @Nullable IdTokenVerifier idTokenVerifier,
                                       @Nullable UserInfoClient userInfoClient,
                                       BackchannelRequestStateStore stateStore,
                                       Clock clock)
    {
        if (idTokenVerifier == null && userInfoClient == null)
        {
            throw new IllegalArgumentException("Either an ID token verifier or a userinfo client is required");
        }

        _cibaClient = Objects.requireNonNull(cibaClient);
        _idTokenVerifier = idTokenVerifier;
        _userInfoClient = userInfoClient;
        _stateStore = Objects.requireNonNull(stateStore);
        _clock = Objects.requireNonNull(clock);
    }

    /**
     * Build the parameters of the upstream backchannel authentication request, typically {@code scope},
     * {@code login_hint} and {@code acr_values}.
     *
     * @param authReqId the Curity {@code auth_req_id}
     * @param request   the backchannel authentication request received by Curity
     * @return the upstream request parameters
     * @throws BackchannelRequestRejectedException to reject the request without contacting the upstream provider
     */
    protected abstract Map<String, String> createUpstreamRequestParameters(String authReqId,
                                                                           BackchannelAuthenticationRequest request);

    /**
     * Decide which attributes to return to the client while the upstream request is pending. Called for every
     * {@code authorization_pending} upstream response, including the first poll when {@link #pollOnStart()} is
     * true. For {@code slow_down} responses it is not called and the previous attributes are kept.
     * <p>
     * The returned map <em>replaces</em> the previous attributes, which are available in
     * {@code state.responseAttributes()}. To keep data that the provider only returns once, such as a binding
     * message in the first pending response, return the previous attributes when {@code errorDescription} has no
     * new data. If this method throws, the previous attributes are kept.
     * <p>
     * The default returns the previous attributes, i.e. none unless a subclass added some.
     *
     * @param errorDescription the {@code error_description} of the upstream token response, if any
     * @param state            the current state of the request, holding the previous attributes
     * @return the attributes to return to the client
     */
    protected Map<String, String> createPendingResponseAttributes(@Nullable String errorDescription,
                                                                  BackchannelRequestState state)
    {
        return state.responseAttributes();
    }

    /**
     * Whether to poll the upstream token endpoint once right after starting the request, so that the attributes
     * from {@link #createPendingResponseAttributes} can be included in the backchannel authentication response.
     * <p>
     * If that first poll fails, also for temporary reasons, the start fails with {@code server_error}, since the
     * data the client needs could not be obtained. The upstream request is then left to expire.
     * <p>
     * The default is false.
     *
     * @return true to poll on start
     */
    protected boolean pollOnStart()
    {
        return false;
    }

    /**
     * Called after the upstream request was started, before the state is saved. Override to store additional
     * data with {@link BackchannelRequestState#withData}.
     *
     * @param request  the backchannel authentication request received by Curity
     * @param response the upstream response
     * @param state    the initial state
     * @return the state to save
     */
    protected BackchannelRequestState onStarted(BackchannelAuthenticationRequest request,
                                                BackchannelAuthenticationResponse response,
                                                BackchannelRequestState state)
    {
        return state;
    }

    /**
     * The names of claims that become context attributes rather than subject attributes.
     *
     * @return claim names
     */
    protected Set<String> contextClaimNames()
    {
        return DEFAULT_CONTEXT_CLAIM_NAMES;
    }

    /**
     * Build the authentication attributes from the upstream claims.
     * <p>
     * The default uses the upstream {@code sub} as subject, puts the claims named by {@link #contextClaimNames()}
     * in the context attributes (prefixed with {@link #UPSTREAM_CONTEXT_PREFIX}) and all other claims in the subject
     * attributes.
     *
     * @param claims the verified ID token claims merged with the userinfo claims (userinfo wins), including
     *               {@code sub}
     * @param tokens the upstream token response
     * @param state  the state of the request
     * @return the authentication attributes
     */
    protected AuthenticationAttributes createAuthenticationAttributes(Map<String, Object> claims,
                                                                      TokenResponseAttributes tokens,
                                                                      BackchannelRequestState state)
    {
        Map<String, Object> subjectClaims = new LinkedHashMap<>();
        Map<String, Object> contextClaims = new LinkedHashMap<>();
        Set<String> contextClaimNames = contextClaimNames();

        claims.forEach((name, value) -> {
            if (value == null || "sub".equals(name))
            {
                return;
            }

            if (contextClaimNames.contains(name))
            {
                contextClaims.put(UPSTREAM_CONTEXT_PREFIX + name, value);
            }
            else
            {
                subjectClaims.put(name, value);
            }
        });

        String subject = (String) claims.get("sub");

        return AuthenticationAttributes.of(
                SubjectAttributes.of(subject, Attributes.fromMap(subjectClaims)),
                ContextAttributes.of(contextClaims));
    }

    /**
     * @return the current time according to the handler's clock
     */
    protected final Instant now()
    {
        return _clock.instant();
    }

    @Override
    public BackchannelStartAuthenticationResult startAuthentication(String authReqId,
                                                                    BackchannelAuthenticationRequest request)
    {
        Map<String, String> parameters;

        try
        {
            parameters = createUpstreamRequestParameters(authReqId, request);
        }
        catch (BackchannelRequestRejectedException e)
        {
            _logger.debug("Rejected backchannel authentication request: {}", e.getError());
            return BackchannelStartAuthenticationResult.error(e.getError(), e.getErrorDescription());
        }

        BackchannelAuthenticationResponse response;

        try
        {
            response = _cibaClient.startAuthentication(parameters);
        }
        catch (OAuthEndpointException e)
        {
            @Nullable String error = e.getError();

            if (error != null && CLIENT_ERRORS_TO_PASS_ON.contains(error))
            {
                return BackchannelStartAuthenticationResult.error(error, e.getErrorDescription());
            }

            _logger.warn("Upstream backchannel authentication failed: {}", e.getMessage());
            return BackchannelStartAuthenticationResult.error(OAuthError.server_error.name(),
                    "Upstream authentication service rejected the request");
        }
        catch (RuntimeException e)
        {
            _logger.warn("Could not call upstream backchannel authentication endpoint: {}", e.getMessage());
            return BackchannelStartAuthenticationResult.error(OAuthError.server_error.name(),
                    "Upstream authentication service unavailable");
        }

        Duration interval = response.interval() != null && response.interval() > 0
                ? Duration.ofSeconds(response.interval())
                : DEFAULT_POLL_INTERVAL;
        BackchannelRequestState state = onStarted(request, response, BackchannelRequestState.started(
                response.authReqId(), now(), Duration.ofSeconds(response.expiresIn()), interval));

        _logger.debug(MASK, "Started upstream backchannel authentication for {}, expires in {} s", authReqId,
                response.expiresIn());

        if (!pollOnStart())
        {
            _stateStore.save(authReqId, state);
            return BackchannelStartAuthenticationResult.ok();
        }

        CibaTokenResult firstResult;

        try
        {
            firstResult = _cibaClient.pollToken(state.upstreamRequestId());
        }
        catch (RuntimeException e)
        {
            _logger.warn("Could not poll upstream token endpoint: {}", e.getMessage());
            return BackchannelStartAuthenticationResult.error(OAuthError.server_error.name(),
                    "Upstream authentication service unavailable");
        }

        if (firstResult instanceof CibaTokenResult.Pending pending)
        {
            state = pending(state.polledAt(now()), pending.errorDescription());
        }
        else if (firstResult instanceof CibaTokenResult.SlowDown)
        {
            state = state.slowedDownAt(now());
        }
        else if (firstResult instanceof CibaTokenResult.Denied)
        {
            return BackchannelStartAuthenticationResult.error(OAuthError.access_denied.name(),
                    "The user denied the request");
        }
        else if (firstResult instanceof CibaTokenResult.Success)
        {
            // Tokens can only be redeemed once, and there is no way to hand over a result from here
            _logger.warn("Upstream request completed before the backchannel request was acknowledged");
            return BackchannelStartAuthenticationResult.error(OAuthError.server_error.name(),
                    "Upstream authentication completed unexpectedly early");
        }
        else
        {
            _logger.warn("First upstream poll did not succeed: {}", firstResult);
            return BackchannelStartAuthenticationResult.error(OAuthError.server_error.name(),
                    "Upstream authentication service failed");
        }

        _stateStore.save(authReqId, state);
        return BackchannelStartAuthenticationResult.ok(toAttributes(state.responseAttributes()));
    }

    @Override
    public Optional<BackchannelAuthenticationResult> checkAuthenticationStatus(String authReqId)
    {
        @Nullable BackchannelRequestState state = _stateStore.load(authReqId);

        if (state == null)
        {
            _logger.debug(MASK, "No upstream request state for {}", authReqId);
            return Optional.empty();
        }

        Instant now = now();

        if (state.isExpired(now))
        {
            _stateStore.remove(authReqId);
            return Optional.of(BackchannelAuthenticationResult.unfinished(BackchannelAuthenticatorState.EXPIRED));
        }

        if (!state.isPollDue(now))
        {
            return Optional.of(started(state));
        }

        CibaTokenResult result;

        try
        {
            result = _cibaClient.pollToken(state.upstreamRequestId());
        }
        catch (RuntimeException e)
        {
            _logger.warn("Could not poll upstream token endpoint, will retry: {}", e.getMessage());
            return Optional.of(retryLater(authReqId, state, now));
        }

        if (result instanceof CibaTokenResult.Pending pending)
        {
            state = pending(state.polledAt(now), pending.errorDescription());
            _stateStore.save(authReqId, state);
            return Optional.of(started(state));
        }

        if (result instanceof CibaTokenResult.SlowDown)
        {
            state = state.slowedDownAt(now);
            _stateStore.save(authReqId, state);
            return Optional.of(started(state));
        }

        if (result instanceof CibaTokenResult.Failed failed && isTemporary(failed))
        {
            _logger.warn("Upstream token endpoint is temporarily unavailable, will retry: status = {}, error = {}",
                    failed.statusCode(), failed.error());
            return Optional.of(retryLater(authReqId, state, now));
        }

        _stateStore.remove(authReqId);

        if (result instanceof CibaTokenResult.Success success)
        {
            return Optional.of(succeeded(success.tokens(), state));
        }

        if (result instanceof CibaTokenResult.Denied)
        {
            return Optional.of(failed("The user denied the request"));
        }

        if (result instanceof CibaTokenResult.Expired)
        {
            return Optional.of(BackchannelAuthenticationResult.unfinished(BackchannelAuthenticatorState.EXPIRED));
        }

        _logger.warn("Upstream token request failed: {}", result);
        return Optional.of(failed("Upstream authentication service failed"));
    }

    @Override
    public void cancelAuthenticationRequest(String authReqId)
    {
        _logger.debug(MASK, "Cancelling backchannel authentication request {}", authReqId);
        _stateStore.remove(authReqId);
    }

    private static boolean isTemporary(CibaTokenResult.Failed failed)
    {
        return failed.statusCode() >= 500 || OAuthError.temporarily_unavailable.name().equals(failed.error());
    }

    private BackchannelAuthenticationResult retryLater(String authReqId, BackchannelRequestState state, Instant now)
    {
        BackchannelRequestState polled = state.polledAt(now);
        _stateStore.save(authReqId, polled);

        return started(polled);
    }

    private BackchannelRequestState pending(BackchannelRequestState state, @Nullable String errorDescription)
    {
        try
        {
            return state.withResponseAttributes(createPendingResponseAttributes(errorDescription, state));
        }
        catch (RuntimeException e)
        {
            _logger.warn("Could not create response attributes from pending upstream response, keeping previous: {}",
                    e.getClass().getName());
            return state;
        }
    }

    private BackchannelAuthenticationResult succeeded(TokenResponseAttributes tokens, BackchannelRequestState state)
    {
        try
        {
            Map<String, Object> claims = new LinkedHashMap<>();
            @Nullable String idTokenSubject = null;

            if (_idTokenVerifier != null)
            {
                @Nullable String idToken = tokens.getIdToken();

                if (idToken == null)
                {
                    _logger.warn("Upstream token response did not contain an ID token");
                    return failed("Upstream token response did not contain an ID token");
                }

                ValidatedJwtAttributes idTokenClaims = _idTokenVerifier.verify(idToken);
                idTokenSubject = idTokenClaims.getSubject();
                claims.putAll(idTokenClaims.asMap());
            }

            if (_userInfoClient != null)
            {
                Map<String, Object> userInfo = _userInfoClient.fetchClaims(tokens.getAccessToken());

                if (idTokenSubject != null && !idTokenSubject.equals(userInfo.get("sub")))
                {
                    _logger.warn("Userinfo sub does not match ID token sub");
                    _logger.debug(MASK, "Userinfo sub {} does not match ID token sub {}", userInfo.get("sub"),
                            idTokenSubject);
                    return failed("Upstream userinfo subject does not match the ID token");
                }

                claims.putAll(userInfo);
            }

            AuthenticationAttributes attributes = createAuthenticationAttributes(claims, tokens, state);
            _logger.debug(MASK, "Upstream authentication succeeded for subject {}", attributes.getSubject());

            return BackchannelAuthenticationResult.succeeded(attributes);
        }
        catch (RuntimeException e)
        {
            // Exception messages may contain token claims, so only the type is logged without masking
            _logger.warn("Could not establish the result of the upstream authentication: {}", e.getClass().getName());
            _logger.debug(MASK, "Failure details: {}", e.getMessage());
            return failed("Could not establish the result of the upstream authentication");
        }
    }

    private static BackchannelAuthenticationResult failed(String message)
    {
        return BackchannelAuthenticationResult.unfinished(BackchannelAuthenticatorState.FAILED, message);
    }

    private static BackchannelAuthenticationResult started(BackchannelRequestState state)
    {
        return BackchannelAuthenticationResult.unfinished(BackchannelAuthenticatorState.STARTED, null,
                toAttributes(state.responseAttributes()));
    }

    private static List<Attribute> toAttributes(Map<String, String> values)
    {
        List<Attribute> attributes = new ArrayList<>(values.size());
        values.forEach((name, value) -> attributes.add(Attribute.of(name, value)));

        return attributes;
    }
}
