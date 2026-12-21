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

import spock.lang.Specification

import java.nio.charset.StandardCharsets

class ClientAuthenticationSpecification extends Specification {

    def "client_secret_basic form-URL-encodes the credentials before base64 encoding them"() {
        when:
        def authentication = ClientAuthentication.clientSecretBasic("client:1", "s3cret/+&")
        def header = authentication.headers()["Authorization"]

        then:
        header.startsWith("Basic ")
        new String(Base64.decoder.decode(header.substring(6)), StandardCharsets.UTF_8) ==
                "client%3A1:s3cret%2F%2B%26"

        and: "No credentials go in the body"
        authentication.formParameters().isEmpty()
        authentication.clientId() == "client:1"
    }

    def "client_secret_post sends the credentials as form parameters"() {
        when:
        def authentication = ClientAuthentication.clientSecretPost("client", "secret")

        then:
        authentication.formParameters() == [client_id: "client", client_secret: "secret"]
        authentication.headers().isEmpty()
    }

    def "The secret is not part of the string representation"() {
        expect:
        !ClientAuthentication.clientSecretBasic("client", "secret").toString().contains("secret")
        !ClientAuthentication.clientSecretPost("client", "secret").toString().contains("secret")
    }
}
