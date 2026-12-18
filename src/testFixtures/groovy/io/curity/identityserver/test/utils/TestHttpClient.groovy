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

import se.curity.identityserver.sdk.alarm.AlarmType
import se.curity.identityserver.sdk.http.HttpHeaders
import se.curity.identityserver.sdk.http.HttpRequest
import se.curity.identityserver.sdk.http.HttpResponse
import se.curity.identityserver.sdk.service.HttpClient

import java.nio.ByteBuffer
import java.time.Duration

/**
 * An implementation of the Curity SDK {@link HttpClient} backed by the JDK HTTP client, for unit testing plugin
 * code that makes HTTP requests against a real (mock) server such as {@link MockCibaProvider}.
 * <p>
 * Plain HTTP only; no TLS configuration, cookies or alarms.
 */
final class TestHttpClient implements HttpClient {

    private final java.net.http.HttpClient _client = java.net.http.HttpClient.newBuilder()
            .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build()

    /**
     * All requests sent through this client, in order.
     */
    final List<HttpRequest> sentRequests = Collections.synchronizedList([])

    @Override
    String getScheme() {
        return "http"
    }

    @Override
    CookieManager cookieManager() {
        return null
    }

    @Override
    HttpRequest.Builder request(URI uri) {
        return new Builder(uri)
    }

    private final class Builder implements HttpRequest.Builder {
        private final URI _uri
        private final Map<String, List<String>> _headers = new LinkedHashMap<>()
        private byte[] _body = new byte[0]
        private Duration _timeout = Duration.ofSeconds(10)

        Builder(URI uri) {
            _uri = uri
        }

        @Override
        HttpRequest.Builder body(HttpRequest.BodyProcessor bodyProcessor) {
            _body = bodyProcessor.bytes
            return this
        }

        @Override
        HttpRequest.Builder expectContinue(boolean enable) {
            return this
        }

        @Override
        HttpRequest.Builder header(String headerName, String value) {
            _headers.computeIfAbsent(headerName) { [] }.add(value)
            return this
        }

        @Override
        HttpRequest.Builder header(String... headers) {
            for (int i = 0; i + 1 < headers.length; i += 2) {
                header(headers[i], headers[i + 1])
            }
            return this
        }

        @Override
        HttpRequest.Builder header(String headerName, Set<String> values) {
            values.each { header(headerName, it) }
            return this
        }

        @Override
        HttpRequest.Builder accept(String acceptHeader) {
            return header("Accept", acceptHeader)
        }

        @Override
        HttpRequest.Builder contentType(String contentType) {
            return header("Content-Type", contentType)
        }

        @Override
        HttpRequest.Builder timeout(Duration duration) {
            _timeout = duration
            return this
        }

        @Override
        HttpRequest.Builder socketTimeout(Duration duration) {
            return this
        }

        @Override
        HttpRequest.Builder followRedirects(HttpClient.Redirect policy) {
            return this
        }

        @Override
        HttpRequest.Builder withoutAlarms() {
            return this
        }

        @Override
        HttpRequest.Builder withoutAlarm(AlarmType alarmType) {
            return this
        }

        // Not annotated: only part of the interface in newer SDK versions
        HttpRequest.Builder maxResponseSize(long maxResponseSizeBytes) {
            return this
        }

        @Override
        HttpRequest method(String method) {
            def request = new Request(_uri, method.toUpperCase(Locale.ROOT), _headers, _body, _timeout)
            sentRequests.add(request)
            return request
        }

        @Override
        HttpRequest get() {
            return method("GET")
        }

        @Override
        HttpRequest post() {
            return method("POST")
        }

        @Override
        HttpRequest put() {
            return method("PUT")
        }
    }

    /**
     * A request sent through {@link TestHttpClient}. The body is available for assertions.
     */
    final class Request implements HttpRequest {
        final URI uri
        final String method
        final Map<String, List<String>> headerMap
        final byte[] body
        private final Duration _timeout

        Request(URI uri, String method, Map<String, List<String>> headerMap, byte[] body, Duration timeout) {
            this.uri = uri
            this.method = method
            this.headerMap = headerMap
            this.body = body
            _timeout = timeout
        }

        @Override
        boolean expectContinue() {
            return false
        }

        @Override
        HttpClient.Redirect followRedirects() {
            return HttpClient.Redirect.NEVER
        }

        @Override
        HttpHeaders headers() {
            return toSdkHeaders(headerMap)
        }

        @Override
        String method() {
            return method
        }

        @Override
        URI uri() {
            return uri
        }

        @Override
        HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1
        }

        @Override
        HttpResponse response() {
            def builder = java.net.http.HttpRequest.newBuilder(uri).timeout(_timeout)
            headerMap.each { name, values -> values.each { builder.header(name, it) } }
            def publisher = body.length > 0
                    ? java.net.http.HttpRequest.BodyPublishers.ofByteArray(body)
                    : java.net.http.HttpRequest.BodyPublishers.noBody()
            builder.method(method, publisher)

            try {
                def response = _client.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray())
                return new Response(this, response)
            } catch (IOException e) {
                throw new HttpClient.HttpClientException("Request to $uri failed", e)
            }
        }
    }

    private static final class Response implements HttpResponse {
        private final Request _request
        private final java.net.http.HttpResponse<byte[]> _response

        Response(Request request, java.net.http.HttpResponse<byte[]> response) {
            _request = request
            _response = response
        }

        @Override
        int statusCode() {
            return _response.statusCode()
        }

        @Override
        HttpRequest request() {
            return _request
        }

        @Override
        URI uri() {
            return _response.uri()
        }

        @Override
        <T> T body(HttpResponse.BodyProcessor<T> processor) {
            byte[] bytes = _response.body() ?: new byte[0]
            processor.onResponseBodyStart(bytes.length, headers(), { long ignored -> })
            processor.onResponseBodyChunk(ByteBuffer.wrap(bytes))
            return processor.onResponseComplete()
        }

        @Override
        HttpHeaders headers() {
            return toSdkHeaders(_response.headers().map())
        }
    }

    private static HttpHeaders toSdkHeaders(Map<String, List<String>> headers) {
        Map<String, List<String>> byLowerCaseName = [:]
        headers.each { name, values -> byLowerCaseName.computeIfAbsent(name.toLowerCase(Locale.ROOT)) { [] }.addAll(values) }

        return HttpHeaders.from({ String name -> byLowerCaseName[name.toLowerCase(Locale.ROOT)] ?: [] },
                byLowerCaseName.keySet())
    }
}
