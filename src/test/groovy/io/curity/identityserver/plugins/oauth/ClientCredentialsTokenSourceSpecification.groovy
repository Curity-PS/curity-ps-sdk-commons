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

package io.curity.identityserver.plugins.oauth

import com.sun.net.httpserver.HttpServer
import io.curity.identityserver.test.utils.TestClock
import io.curity.identityserver.test.utils.TestHttpClient
import io.curity.identityserver.test.utils.TestJson
import org.jose4j.json.JsonUtil
import spock.lang.Specification

import java.nio.charset.StandardCharsets
import java.time.Duration

class ClientCredentialsTokenSourceSpecification extends Specification {

    HttpServer server
    List<String> requestBodies = []
    int status = 200
    Map<String, Object> responseBody = [access_token: "token-1", expires_in: 300]
    TestClock clock = new TestClock()

    def setup() {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0)
        server.createContext("/token") { exchange ->
            requestBodies << new String(exchange.requestBody.readAllBytes(), StandardCharsets.UTF_8)
            def bytes = JsonUtil.toJson(responseBody).getBytes(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.length)
            exchange.responseBody.withCloseable { it.write(bytes) }
        }
        server.start()
    }

    def cleanup() {
        server.stop(0)
    }

    def "A token is requested with the client credentials grant and scope"() {
        when:
        def token = tokenSource("api read").accessToken

        then:
        token == "token-1"
        requestBodies.size() == 1
        requestBodies[0].contains("grant_type=client_credentials")
        requestBodies[0].contains("scope=api+read")
        requestBodies[0].contains("client_id=client")
    }

    def "No scope parameter is sent when no scope is configured"() {
        when:
        tokenSource(null).accessToken

        then:
        !requestBodies[0].contains("scope=")
    }

    def "The token is cached until the refresh margin before expiry"() {
        given:
        def source = tokenSource(null)

        when: "Requesting tokens before the margin"
        source.accessToken
        clock.advance(Duration.ofSeconds(269))
        source.accessToken

        then: "Only one request is made"
        requestBodies.size() == 1

        when: "Passing the margin (300 s lifetime - 30 s margin)"
        responseBody = [access_token: "token-2", expires_in: 300]
        clock.advance(Duration.ofSeconds(1))
        def token = source.accessToken

        then:
        token == "token-2"
        requestBodies.size() == 2
    }

    def "expires_in sent as a string is understood"() {
        given:
        responseBody = [access_token: "token-1", expires_in: "60"]
        def source = tokenSource(null)

        when:
        source.accessToken
        clock.advance(Duration.ofSeconds(31))
        source.accessToken

        then: "The token was refreshed after 60 - 30 seconds, not after the 5 minute default"
        requestBodies.size() == 2
    }

    def "Invalidating the token forces a new request"() {
        given:
        def source = tokenSource(null)
        source.accessToken

        when:
        source.invalidate()
        source.accessToken

        then:
        requestBodies.size() == 2
    }

    def "Tokens shorter lived than the margin are not reused"() {
        given:
        responseBody = [access_token: "short", expires_in: 10]
        def source = tokenSource(null)

        when:
        source.accessToken
        source.accessToken

        then:
        requestBodies.size() == 2
    }

    def "An error response is thrown"() {
        given:
        status = 401
        responseBody = [error: "invalid_client"]

        when:
        tokenSource(null).accessToken

        then:
        def e = thrown(OAuthEndpointException)
        e.statusCode == 401
        e.error == "invalid_client"
    }

    private ClientCredentialsTokenSource tokenSource(String scope) {
        def endpoint = URI.create("http://localhost:${server.address.port}/token")
        return new ClientCredentialsTokenSource(endpoint, ClientAuthentication.clientSecretPost("client", "secret"),
                scope, new TestHttpClient(), new TestJson(), clock, Duration.ofSeconds(30))
    }
}
