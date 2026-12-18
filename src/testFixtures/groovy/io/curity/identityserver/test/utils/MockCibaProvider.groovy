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

package io.curity.identityserver.test.utils

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.jose4j.json.JsonUtil
import org.jose4j.jwk.JsonWebKeySet
import org.jose4j.jwk.RsaJsonWebKey
import org.jose4j.jwk.RsaJwkGenerator
import org.jose4j.jws.AlgorithmIdentifiers
import org.jose4j.jws.JsonWebSignature
import org.jose4j.jwt.JwtClaims

import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * An in-process OpenID Connect CIBA provider (poll mode) for testing backchannel authenticators that delegate to an
 * upstream CIBA service.
 * <p>
 * It serves discovery metadata, a JWKS, a backchannel authentication endpoint, a token endpoint and a userinfo
 * endpoint over plain HTTP. ID tokens are signed with a generated RSA key published in the JWKS.
 * <p>
 * The outcome of each backchannel authentication request is scripted as a list of {@link Step steps}: each poll of
 * the token endpoint consumes one step, and the last step is repeated.
 * <pre>
 * def provider = MockCibaProvider.start()
 * provider.scriptNextAuthentication(
 *         MockCibaProvider.pending("Snedig redning"),
 *         MockCibaProvider.success(sub: "user-1", name: "Kari Nordmann"))
 * </pre>
 * To make it reachable from a Curity container, start it with the host name the container uses for the host, e.g.
 * {@code MockCibaProvider.start(hostName: "host.testcontainers.internal")} together with
 * {@code Testcontainers.exposeHostPorts(provider.port)}.
 */
final class MockCibaProvider implements AutoCloseable {

    /**
     * One scripted response of the token endpoint.
     */
    static final class Step {
        final int status
        final Map<String, Object> body
        final Map<String, Object> claims

        private Step(int status, Map<String, Object> body, Map<String, Object> claims) {
            this.status = status
            this.body = body
            this.claims = claims
        }

        boolean isSuccess() {
            return claims != null
        }
    }

    final String clientId
    final String clientSecret
    final String issuer
    final int port

    /**
     * The {@code expires_in} returned by the backchannel authentication endpoint.
     */
    long expiresIn = 120

    /**
     * The {@code interval} returned by the backchannel authentication endpoint, or null to omit it.
     */
    Number interval = 1

    /**
     * When true (default), success claims are included in the ID token as well as in the userinfo response.
     * When false, the ID token only contains {@code sub} and the protocol claims.
     */
    boolean claimsInIdToken = true

    /**
     * When false, successful token responses contain no ID token.
     */
    boolean includeIdToken = true

    /**
     * Claims merged into (and overriding) the userinfo response, e.g. to return a different {@code sub}.
     */
    Map<String, Object> userInfoOverrides = [:]

    /**
     * Form parameters of every backchannel authentication request received, in order.
     */
    final List<Map<String, String>> backchannelRequests = new CopyOnWriteArrayList<>()

    /**
     * Form parameters of every token request received, in order.
     */
    final List<Map<String, String>> tokenRequests = new CopyOnWriteArrayList<>()

    private final HttpServer _server
    private final RsaJsonWebKey _signingKey
    private final Map<String, List<Step>> _scriptsByAuthReqId = new ConcurrentHashMap<>()
    private final Map<String, Map<String, Object>> _claimsByAccessToken = new ConcurrentHashMap<>()
    private final List<List<Step>> _nextScripts = new CopyOnWriteArrayList<>()
    private volatile Map<String, Object> _nextBackchannelError

    private MockCibaProvider(String clientId, String clientSecret, String hostName) {
        this.clientId = clientId
        this.clientSecret = clientSecret

        _signingKey = RsaJwkGenerator.generateJwk(2048)
        _signingKey.keyId = UUID.randomUUID().toString()
        _signingKey.algorithm = AlgorithmIdentifiers.RSA_USING_SHA256

        _server = HttpServer.create(new InetSocketAddress("0.0.0.0", 0), 0)
        port = _server.address.port
        issuer = "http://$hostName:$port"

        _server.createContext("/.well-known/openid-configuration") { handle(it) { discovery() } }
        _server.createContext("/jwks") { handle(it) { jwks() } }
        _server.createContext("/ciba") { handle(it) { backchannelAuthentication(it) } }
        _server.createContext("/token") { handle(it) { token(it) } }
        _server.createContext("/userinfo") { handle(it) { userInfo(it) } }
        _server.start()
    }

    /**
     * Start a provider on a random free port.
     *
     * @param options optional {@code clientId}, {@code clientSecret} and {@code hostName} (default
     * {@code localhost}, used in the issuer and endpoint URLs)
     * @return the running provider
     */
    static MockCibaProvider start(Map<String, String> options = [:]) {
        return new MockCibaProvider(
                options.clientId ?: "ciba-client",
                options.clientSecret ?: "ciba-secret",
                options.hostName ?: "localhost")
    }

    /** @return {@code authorization_pending}, optionally with an {@code error_description} */
    static Step pending(String errorDescription = null) {
        return error(400, "authorization_pending", errorDescription)
    }

    /** @return {@code slow_down} */
    static Step slowDown(String errorDescription = null) {
        return error(400, "slow_down", errorDescription)
    }

    /** @return {@code access_denied} */
    static Step denied(String errorDescription = null) {
        return error(400, "access_denied", errorDescription)
    }

    /** @return {@code expired_token} */
    static Step expired(String errorDescription = null) {
        return error(400, "expired_token", errorDescription)
    }

    /** @return any error response */
    static Step error(int status, String error, String errorDescription = null) {
        Map<String, Object> body = [error: error]
        if (errorDescription != null) {
            body.error_description = errorDescription
        }
        return new Step(status, body, null)
    }

    /**
     * @param claims the user claims; must contain {@code sub}
     * @return a successful token response for a user with the given claims
     */
    static Step success(Map<String, Object> claims) {
        if (!(claims.sub instanceof String)) {
            throw new IllegalArgumentException("claims must contain sub")
        }
        return new Step(200, [:], new LinkedHashMap<>(claims))
    }

    /**
     * Set the outcome of the next backchannel authentication request. Scripts are used in the order given; a
     * request without a script stays pending.
     *
     * @param steps the token endpoint responses, one per poll; the last one is repeated
     */
    void scriptNextAuthentication(Step... steps) {
        if (steps.length == 0) {
            throw new IllegalArgumentException("At least one step is required")
        }
        _nextScripts.add(steps.toList())
    }

    /**
     * Make the next backchannel authentication request fail.
     */
    void rejectNextBackchannelRequest(int status, String error, String errorDescription = null) {
        _nextBackchannelError = [status: status, error: error, error_description: errorDescription]
    }

    /** @return the backchannel authentication endpoint */
    URI getBackchannelAuthenticationEndpoint() {
        return URI.create("$issuer/ciba")
    }

    /** @return the token endpoint */
    URI getTokenEndpoint() {
        return URI.create("$issuer/token")
    }

    /** @return the userinfo endpoint */
    URI getUserInfoEndpoint() {
        return URI.create("$issuer/userinfo")
    }

    /** @return the JWKS endpoint */
    URI getJwksUri() {
        return URI.create("$issuer/jwks")
    }

    /**
     * Sign arbitrary claims with the provider key, e.g. to test ID token validation failures.
     */
    String sign(Map<String, Object> claims) {
        def jws = new JsonWebSignature()
        jws.payload = JsonUtil.toJson(claims)
        jws.key = _signingKey.privateKey
        jws.keyIdHeaderValue = _signingKey.keyId
        jws.algorithmHeaderValue = AlgorithmIdentifiers.RSA_USING_SHA256
        return jws.compactSerialization
    }

    @Override
    void close() {
        _server.stop(0)
    }

    private List discovery() {
        return [200, [
                issuer                               : issuer,
                jwks_uri                             : jwksUri.toString(),
                token_endpoint                       : tokenEndpoint.toString(),
                userinfo_endpoint                    : userInfoEndpoint.toString(),
                backchannel_authentication_endpoint  : backchannelAuthenticationEndpoint.toString(),
                backchannel_token_delivery_modes_supported: ["poll"],
                grant_types_supported                : ["urn:openid:params:grant-type:ciba"],
                token_endpoint_auth_methods_supported: ["client_secret_basic", "client_secret_post"]
        ]]
    }

    private List jwks() {
        return [200, JsonUtil.parseJson(new JsonWebKeySet(_signingKey).toJson())]
    }

    private List backchannelAuthentication(HttpExchange exchange) {
        def parameters = formParameters(exchange)
        if (!clientAuthenticated(exchange, parameters)) {
            return [401, [error: "invalid_client"]]
        }
        backchannelRequests.add(parameters.findAll { it.key != "client_secret" })

        def error = _nextBackchannelError
        if (error != null) {
            _nextBackchannelError = null
            return [error.status, error.findAll { it.key != "status" && it.value != null }]
        }

        def authReqId = UUID.randomUUID().toString()
        _scriptsByAuthReqId[authReqId] = new ArrayList<>(_nextScripts ? _nextScripts.remove(0) : [pending()])

        Map<String, Object> body = [auth_req_id: authReqId, expires_in: expiresIn]
        if (interval != null) {
            body.interval = interval
        }
        return [200, body]
    }

    private List token(HttpExchange exchange) {
        def parameters = formParameters(exchange)
        if (!clientAuthenticated(exchange, parameters)) {
            return [401, [error: "invalid_client"]]
        }
        tokenRequests.add(parameters.findAll { it.key != "client_secret" })

        if (parameters.grant_type != "urn:openid:params:grant-type:ciba") {
            return [400, [error: "unsupported_grant_type"]]
        }

        List<Step> script = _scriptsByAuthReqId[parameters.auth_req_id]
        if (script == null) {
            return [400, [error: "invalid_grant"]]
        }

        Step step = script.size() > 1 ? script.remove(0) : script[0]
        if (!step.success) {
            return [step.status, step.body]
        }

        // An auth_req_id can only be redeemed once
        _scriptsByAuthReqId.remove(parameters.auth_req_id)
        return [200, issueTokens(step.claims)]
    }

    private List userInfo(HttpExchange exchange) {
        def authorization = exchange.requestHeaders.getFirst("Authorization")
        def claims = authorization?.startsWith("Bearer ") ? _claimsByAccessToken[authorization.substring(7)] : null
        if (claims == null) {
            return [401, [error: "invalid_token"]]
        }
        return [200, claims + userInfoOverrides]
    }

    private Map<String, Object> issueTokens(Map<String, Object> claims) {
        def accessToken = UUID.randomUUID().toString()
        _claimsByAccessToken[accessToken] = claims

        def idTokenClaims = new JwtClaims()
        if (claimsInIdToken) {
            claims.each { name, value -> idTokenClaims.setClaim(name, value) }
        }
        idTokenClaims.subject = claims.sub
        idTokenClaims.issuer = issuer
        idTokenClaims.setAudience(clientId)
        idTokenClaims.setIssuedAtToNow()
        idTokenClaims.setExpirationTimeMinutesInTheFuture(5)

        Map<String, Object> response = [
                access_token: accessToken,
                token_type  : "Bearer",
                expires_in  : 300
        ]
        if (includeIdToken) {
            response.id_token = sign(idTokenClaims.claimsMap)
        }
        return response
    }

    private boolean clientAuthenticated(HttpExchange exchange, Map<String, String> parameters) {
        def authorization = exchange.requestHeaders.getFirst("Authorization")
        if (authorization?.startsWith("Basic ")) {
            def decoded = new String(Base64.decoder.decode(authorization.substring(6)), StandardCharsets.UTF_8)
            def separator = decoded.indexOf(":")
            if (separator < 0) {
                return false
            }
            def id = URLDecoder.decode(decoded.substring(0, separator), StandardCharsets.UTF_8)
            def secret = URLDecoder.decode(decoded.substring(separator + 1), StandardCharsets.UTF_8)
            return id == clientId && secret == clientSecret
        }
        return parameters.client_id == clientId && parameters.client_secret == clientSecret
    }

    private static Map<String, String> formParameters(HttpExchange exchange) {
        def body = new String(exchange.requestBody.readAllBytes(), StandardCharsets.UTF_8)
        if (body.isBlank()) {
            return [:]
        }
        return body.split("&").collectEntries { pair ->
            def parts = pair.split("=", 2)
            [(URLDecoder.decode(parts[0], StandardCharsets.UTF_8)):
                     parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : ""]
        } as Map<String, String>
    }

    private static void handle(HttpExchange exchange, Closure<List> handler) {
        try {
            def result = handler.call(exchange) as List
            def bytes = JsonUtil.toJson(result[1] as Map).getBytes(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json; charset=UTF-8")
            exchange.sendResponseHeaders(result[0] as int, bytes.length)
            exchange.responseBody.withCloseable { it.write(bytes) }
        } catch (Exception e) {
            def bytes = JsonUtil.toJson([error: "server_error", error_description: e.message ?: e.class.name])
                    .getBytes(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(500, bytes.length)
            exchange.responseBody.withCloseable { it.write(bytes) }
        } finally {
            exchange.close()
        }
    }
}
