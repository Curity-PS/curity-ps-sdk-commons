# curity-ps-sdk-commons

[![Quality](https://img.shields.io/badge/quality-demo-red)](https://curity.io/resources/code-examples/status/)

Curity SDK Commons, a package of Java utility classes for the Curity Identity Server plugin development

This package is private for the time being, when we are ready we can make it public.

The release action for this github project creates a package in the maven repo, which can be used with authentication.
But easier to build it locally as long as its private.

This is ongoing development, and is not yet ready for production use. The library is not supported by Curity
Professional Services.

## Build

Use `./gradlew build` to build the project. The resulting JAR file will be located in the `build/libs` directory and be
named `curity-ps-sdk-commons-X.X.X.jar`.

To be able to use the jar as a dependency in local projects, run `./gradlew publishToMavenLocal`. This will publish the
jar to your local maven repository. You can then use it in your projects by adding a dependency to your `build.gradle`
file:

```groovy
    implementation 'io.curity:curity-ps-sdk-commons:<version>'
```

## Publish to GitHub artifact storage

There is an action to create a release and publish the JAR file to the GitHub artifact storage. This can be used to
share the JAR file with other developers or to use it in other projects.

## Test Utils

The library includes test utilities for integration testing Curity Identity Server plugins. These are published as
[Gradle test fixtures](https://docs.gradle.org/current/userguide/java_test_fixtures.html) and can be consumed by adding:

```groovy
testImplementation testFixtures('io.curity:curity-ps-sdk-commons:<version>')
```

All transitive dependencies (Testcontainers, HtmlUnit, Spock, etc.) are included automatically.

### CurityServerContainer

A [Testcontainers](https://www.testcontainers.org/)-based container that runs a Curity Identity Server instance
with plugins and configuration pre-installed. Create instances using the `withVersion` factory method:

```groovy
def container = CurityServerContainer.withVersion("11.0")
container.start()
```

Add one or more plugins by pointing to the plugin release folder:

```groovy
def container = CurityServerContainer.withVersion("11.0")
        .withPlugin("build/distributions/my-plugin")
        .withPlugin("build/distributions/another-plugin")
container.start()
```

Supply additional configuration XML files that are merged with the bundled base configuration on startup:

```groovy
def container = CurityServerContainer.withVersion("11.0")
        .withPlugin("build/distributions/my-plugin")
        .withConfiguration("src/test/resources/my-plugin-config.xml")
        .withConfiguration("src/test/resources/extra-config.xml")
container.start()
```

Pass environment variables into the container (useful for parameterized configuration):

```groovy
def container = CurityServerContainer.withVersion("11.0")
        .withPlugin("build/distributions/my-plugin")
        .withConfiguration("src/test/resources/my-plugin-config.xml")
        .withEnvVariables(["MY_SETTING": "value1", "OTHER_SETTING": "value2"])
container.start()
```

#### Overriding the image

To test against an unreleased build or a locally produced image, use the `withImage` factory instead of
`withVersion`:

```groovy
def container = CurityServerContainer.withImage("docker.io/curity/local-build:dev")
        .withPlugin("build/distributions/my-plugin")
container.start()
```

#### Overriding the image via environment variables

The base image can be overridden at runtime via environment variables, which take precedence over
`withImage` / `withVersion`:

- `TEST_IMAGE` — overrides the repository portion (e.g. `docker.io/curity/local-build`)
- `TEST_VERSION` — overrides the tag portion (e.g. `11.3`)

Either can be set independently. For example, to run the test suite against version 11.3 without touching
the code:

```sh
TEST_VERSION=11.3 ./gradlew integrationTest
```

To run against a locally built image with a specific tag:

```sh
TEST_IMAGE=docker.io/curity/local-build TEST_VERSION=dev ./gradlew integrationTest
```

If the overridden image does not contain the `idsvr` user (e.g. a stripped-down local build), it is
created on the fly during the layered image build so the chown and `USER idsvr` switch still succeed.

After the container has started, use the convenience accessors to connect to it:

```groovy
container.adminUrl          // https://localhost:<mapped-port>
container.runtimeUrl        // https://localhost:<mapped-port>
container.adminPort         // mapped admin port
container.runtimePort       // mapped runtime port
container.mtlsRuntimePort   // mapped mTLS runtime port
```

You can also load configuration or run idsh commands at runtime:

```groovy
container.loadXmlConfig('<config>...</config>')

container.runIdshCommands([
        "configure",
        "set environments environment some-setting some-value",
        "commit",
        "exit no-confirm",
        "exit"
])
```

### TestOAuthClient

An OAuth 2.0 test client that drives the authorization code flow using a headless browser. It navigates
to the authorization endpoint, follows redirects to the authentication page, intercepts the redirect back
to the `redirect_uri` to capture the authorization code, and exchanges it for tokens.

A default client is provided with pre-configured client credentials and support for code flow and token introspection.

Create a default client using the container's endpoint URLs:

```groovy
def browser = HeadlessBrowser.create()
def client = TestOAuthClient.defaultClient(
        browser,
        container.authorizationEndpointUrl,
        container.tokenEndpointUrl
)
```

Optionally pass `acr_values` to select a specific authenticator:

```groovy
def client = TestOAuthClient.defaultClient(
        browser,
        container.authorizationEndpointUrl,
        container.tokenEndpointUrl,
        "urn:se:curity:authentication:html-form:my-authenticator"
)
```

Request a specific scope and acr value to select an authenticator and control which scopes are issued:

```groovy
def client = TestOAuthClient.defaultClient(
        browser,
        container.authorizationEndpointUrl,
        container.tokenEndpointUrl,
        "urn:se:curity:authentication:html-form:my-authenticator",
        "openid profile"
)
```

You can also override scope and acr values per flow, for example to test different authenticators
with the same client:

```groovy
client.codeFlow("openid email", "urn:se:curity:authentication:html-form:other-authenticator")
```

Run the authorization code flow. After `codeFlow()`, the browser is on the authentication page where
you can interact with form fields. Example Spock test:

```groovy
when: "The code flow is started and the user authenticates"
client.codeFlow()
client.browser.typeByCss("#userName", "testuser")
client.browser.typeByCss("#password", "secret")
client.browser.clickByCss("#login-btn")

then: "The flow completes with an authorization code"
client.flowComplete

when: "The code is exchanged for tokens"
def tokens = client.exchangeCode()

then: "An access token is returned"
tokens.accessToken != null
```

Pass extra parameters to the authorization request, such as `login_hint` or `prompt`:

```groovy
client.codeFlow(null, null, [login_hint: "user@example.com", prompt: "login"])
```

Reset the client state to reuse it for another flow:

```groovy
client.reset()
client.codeFlow()
```

Introspect the access token to verify its claims:

```groovy
when: "The access token is introspected"
def introspection = client.introspect(tokens.accessToken)

then: "The token is active and contains the expected subject"
introspection.active == true
introspection.sub == "testuser"
```

For machine-to-machine flows that don't require a browser, create a client credentials client:

```groovy
def client = TestOAuthClient.clientCredentialsClient(
        "my-client-id",
        "my-client-secret",
        container.tokenEndpointUrl,
        "requested-scope"
)

def tokens = client.clientCredentials()
tokens.accessToken != null
```

### GraphQLClient

A test client for the Curity Identity Server's User Management GraphQL API. It authenticates using
the client credentials grant via a `TestOAuthClient` and lazily fetches an access token on the first
request, reusing it for all subsequent calls.

```groovy
def graphql = new GraphQLClient(
        container.runtimeUrl + "/graph",
        container.tokenEndpointUrl
)
```

Execute arbitrary queries or mutations:

```groovy
def result = graphql.query("query { accounts { edges { node { id userName } } } }")
```

Convenience methods are provided for SSO bucket operations:

```groovy
graphql.storeBucket("testuser", "tokens", [sessionId: "abc123"])
def bucket = graphql.getBucket("testuser", "tokens")
graphql.deleteBucket("testuser", "tokens")
```

### HeadlessBrowser

An [HtmlUnit](https://www.htmlunit.org/)-based headless browser for interacting with web pages in
integration tests. It is configured to trust all SSL certificates and can optionally use a client
certificate for mTLS.

```groovy
def browser = HeadlessBrowser.create()

// Navigate and interact with pages
browser.navigate("https://localhost:8443/some-page")
browser.typeByCss("#username", "admin")
browser.clickByCss("#submit")

// Wait for elements to appear
browser.waitForElement(".success-message")
```

Clear cookies between flows (e.g. to test SSO or re-authentication):

```groovy
browser.clearCookies()
```

For mTLS authentication, supply a keystore:

```groovy
def keystoreUrl = new File("src/test/resources/client.p12").toURI().toURL()
def browser = HeadlessBrowser.create(keystoreUrl, "changeit")
```

### MockCibaProvider

An in-process OpenID Connect CIBA provider (poll mode) for testing backchannel authenticators that delegate to an
upstream CIBA service. It serves discovery metadata, a JWKS, a backchannel authentication endpoint, a token endpoint
and a userinfo endpoint over plain HTTP, and signs ID tokens with a generated RSA key.

Script the token endpoint responses of the next backchannel authentication request. Each poll consumes one step and
the last step is repeated; a request without a script stays pending:

```groovy
def provider = MockCibaProvider.start()   // clientId "ciba-client", clientSecret "ciba-secret"

provider.scriptNextAuthentication(
        MockCibaProvider.pending("Snedig redning"),
        MockCibaProvider.success(sub: "user-1", name: "Kari Nordmann"))

provider.rejectNextBackchannelRequest(400, "unknown_user_id")

provider.backchannelRequests   // form parameters received, for assertions
provider.tokenRequests
```

Other steps are `slowDown()`, `denied()`, `expired()` and `error(status, error, description)`. Set
`provider.claimsInIdToken = false` to only return claims from userinfo.

To reach the provider from a `CurityServerContainer`, start it with the host name the container uses for the host.
The provider uses plain HTTP, so the HTTP client the plugin uses must allow the `http` scheme:

```groovy
def provider = MockCibaProvider.start(hostName: "host.testcontainers.internal")
Testcontainers.exposeHostPorts(provider.port)
```

### TestHttpClient and TestClock

`TestHttpClient` implements the SDK `HttpClient` on top of the JDK HTTP client, so plugin code can be unit tested
against a real (mock) server such as `MockCibaProvider`. Plain HTTP only.

`TestClock` is a `java.time.Clock` that only moves when `advance(Duration)` is called, for testing polling intervals
and token expiry.

## Library Utilities

### JWT Validation

The library provides utilities for validating JWT tokens with support for two key resolution strategies:
JWKS URI and configured verification key.

#### Standalone usage with `JwtValidatorManagedObject`

Add `JwtValidatorConfiguration` to your plugin's configuration interface, then create a
managed object in your plugin descriptor:

```java
public interface MyPluginConfiguration extends Configuration {
    JwtValidatorConfiguration getJwtValidatorConfig();
}
```

Use the managed object to validate tokens:

```java
var managedObject = new JwtValidatorManagedObject<>(config, config.getJwtValidatorConfig());
ValidatedJwtAttributes attributes = managedObject.validate(jwtToken);
String subject = attributes.getSubject();
String scope = attributes.getScope();
```

The key resolution strategy is configured via the `KeyResolverConfiguration` OneOf, which supports either:

- **JWKS URI** — resolves keys dynamically from a JWKS endpoint (requires an `HttpClient` and the JWKS URI)
- **Verification Crypto Store** — uses a statically configured asymmetric verification key

#### Usage via `OpenIdDiscoveryManagedObject`

If you use `OpenIdDiscoveryManagedObject`, a `JwtValidator` is automatically configured using the
`jwks_uri` from the discovered provider metadata:

```java
var discovery = new OpenIdDiscoveryManagedObject<>(config, discoveryConfig);
JwtValidator validator = discovery.getJwtValidator();
ValidatedJwtAttributes attributes = validator.validateJwt(jwtToken, expectedIssuer, expectedAudience);
```

You can optionally exclude specific claims from the validated result:

```java
var attributes = validator.validateJwt(jwtToken, issuer, audience, Set.of("nbf", "iat"));
```

By default `exp` and `nbf` are checked only when present, without clock skew. To allow clock skew or require `exp`,
pass a `JwtTimeValidation`:

```java
var timeValidation = new JwtTimeValidation(Duration.ofSeconds(60), true); // allowed clock skew, require exp
var attributes = validator.validateJwt(jwtToken, issuer, audience, Set.of(), timeValidation);
```

`JwksUriJwtValidator` and `ConfiguredKeyJwtValidator` support it. Other `JwtValidator` implementations ignore the
options unless they override the method.

#### `ValidatedJwtAttributes`

A typed wrapper over the validated JWT claims map with null-safe getters:

- `getSubject()` — the `sub` claim
- `getScope()` — the `scope` claim
- `getAudience()` — the `aud` claim
- `getIssuer()` — the `iss` claim

### Opaque Token Validation (RFC 7662)

The library provides utilities for validating opaque access tokens via token introspection.

#### Standalone usage with `OpaqueTokenValidatorManagedObject`

Add `OpaqueTokenValidatorConfiguration` to your plugin's configuration interface, then create a
managed object in your plugin descriptor:

```java
public interface MyPluginConfiguration extends Configuration {
    OpaqueTokenValidatorConfiguration getIntrospectionConfig();
}
```

Use the managed object to validate tokens:

```java
var managedObject = new OpaqueTokenValidatorManagedObject<>(config, config.getIntrospectionConfig());
IntrospectionAttributes attributes = managedObject.validate(opaqueToken);
String subject = attributes.getSubject();
String scope = attributes.getScope();
```

#### Usage via `OpenIdDiscoveryManagedObject`

If you already use `OpenIdDiscoveryManagedObject`, pass client credentials to the constructor to
automatically configure an opaque token validator using the discovered introspection endpoint:

```java
var discovery = new OpenIdDiscoveryManagedObject<>(config, discoveryConfig, clientId, clientSecret);
OpaqueTokenValidator validator = discovery.getOpaqueTokenValidator();
IntrospectionAttributes attributes = validator.validateToken(token, expectedIssuer, expectedAudience);
```

#### `IntrospectionAttributes`

A typed wrapper over the introspection response map with null-safe getters:

- `isActive()` — whether the token is active
- `getSubject()` — the `sub` claim
- `getScope()` — the `scope` claim
- `getClientId()` — the `client_id` claim
- `getIssuer()` — the `iss` claim
- `getAudiences()` — the `aud` claim as a list (handles both string and array formats)
- `getTokenType()` — the `token_type` claim
- `getExpiration()` — the `exp` claim


### Backchannel authentication via an upstream CIBA provider

The `ciba` package contains the building blocks for backchannel authenticators that delegate to an upstream OpenID
Connect CIBA provider using the poll mode.

#### `AbstractCibaProxyHandler`

A `BackchannelAuthenticationHandler` that starts the upstream request, stores its state, polls the upstream token
endpoint (at most once per upstream `interval`, honouring `slow_down`), verifies the ID token, fetches userinfo and
builds the authentication attributes. Subclasses only provide the upstream request parameters:

```java
public final class MyBackchannelHandler extends AbstractCibaProxyHandler
{
    public MyBackchannelHandler(MyConfig config, OpenIdDiscoveryManagedObject<MyConfig> discovery)
    {
        super(CibaClient.fromDiscovery(discovery, ClientAuthentication.clientSecretBasic(config.getClientId(),
                        config.getClientSecret()), config.getJson()),
                IdTokenVerifier.fromDiscovery(discovery, config.getClientId()),
                UserInfoClient.fromDiscovery(discovery, config.getJson()),
                new BackchannelRequestStateStore(config.getSessionManager(), config.getJson(), "my-ciba"),
                Clock.systemUTC());
    }

    @Override
    protected Map<String, String> createUpstreamRequestParameters(String authReqId,
                                                                  BackchannelAuthenticationRequest request)
    {
        if (!request.getSubject().startsWith("nin:"))
        {
            throw new BackchannelRequestRejectedException(OAuthError.invalid_request, "Unsupported login_hint");
        }
        return Map.of("scope", "openid profile", "login_hint", request.getSubject());
    }
}
```

Optional hooks:

- `pollOnStart()`: poll once right after starting, so that data the provider only returns in pending token
  responses can be included in the backchannel authentication response.
- `createPendingResponseAttributes(errorDescription, state)`: attributes returned to the client while the request is
  pending, e.g. a binding message or QR code data taken from the upstream `error_description`. It is called for every
  `authorization_pending` response (not for `slow_down`, which keeps the previous attributes). The returned map
  replaces the previous attributes, which are in `state.responseAttributes()`; return those to keep data the provider
  only sends once. If the hook throws, the previous attributes are kept.
- `onStarted(request, response, state)`: store extra data in the request state.
- `createAuthenticationAttributes(claims, tokens, state)` and `contextClaimNames()`: by default the subject is the
  upstream `sub`, token and authentication claims (`iss`, `aud`, `exp`, `acr`, `amr`, `auth_time`, ...) become
  context attributes prefixed with `upstream_` (e.g. `upstream_acr`, so they do not collide with Curity's own `acr`,
  `sid` and `auth_time`), and all other claims become subject attributes.

Upstream errors `invalid_request`, `access_denied`, `unknown_user_id`, `expired_login_hint_token`,
`missing_user_code`, `invalid_user_code` and `invalid_binding_message` are passed on to the client; any other
upstream error becomes `server_error`. While polling, network errors, HTTP 5xx and `temporarily_unavailable` are
treated as temporary: the request stays pending until it succeeds, fails or expires.

#### Building blocks

- `CibaClient`: calls the backchannel authentication endpoint and polls the token endpoint, returning a
  `CibaTokenResult` (`Pending`, `SlowDown`, `Denied`, `Expired`, `Failed` or `Success`). The `error_description` is
  kept on non-successful results. More result types may be added later, so handle unknown ones.
- `BackchannelRequestState` / `BackchannelRequestStateStore`: immutable request state (upstream id, expiry, poll
  interval, response attributes, extra data) persisted as JSON in the backchannel authenticator's `SessionManager`.
- `ClientAuthentication`: `client_secret_basic` or `client_secret_post`; implement the interface for other methods.
- `UserInfoClient` and `IdTokenVerifier`: userinfo calls and ID token verification, created from an
  `OpenIdDiscoveryManagedObject`, which now also exposes `getUserInfoEndpoint()` and `getIssuer()`.

### Client credentials tokens

`ClientCredentialsTokenSource` obtains access tokens with the client credentials grant and caches them until shortly
before they expire (30 seconds by default). It is thread safe; keep one in a managed object so the token is shared
between requests, and call `invalidate()` when an API rejects the token.

```java
var tokens = new ClientCredentialsTokenSource(tokenEndpoint,
        ClientAuthentication.clientSecretBasic(clientId, clientSecret), "signicat-api", httpClient, json);
String accessToken = tokens.getAccessToken();
```
