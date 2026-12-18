# CLAUDE.md

## Project overview

Curity PS SDK Commons — a Java/Groovy library of utility classes for developing plugins for the Curity Identity Server.
Published as `io.curity:curity-ps-sdk-commons` to GitHub Packages and consumed by many plugin repositories.

The library has two parts:

1. **Main library** (`src/main/java`) — utility classes like JWT validation, opaque token validation, PKCE helpers, URI
   helpers, OpenID metadata management, OAuth clients and support for backchannel (CIBA) authenticators.
2. **Test fixtures** (`src/testFixtures/groovy`) — reusable test utilities published via Gradle's `java-test-fixtures`
   plugin. Consumers add `testImplementation testFixtures('io.curity:curity-ps-sdk-commons:<version>')` to get all test
   utilities with transitive dependencies.

## Breaking changes are forbidden

This library is a dependency of many plugins that upgrade independently. **Never make a breaking change**, in the main
library or in the test fixtures. This rule has no exceptions unless the user explicitly asks for a breaking change in
the current conversation.

A change is breaking if code or tests that compile and pass against the previous release could fail to compile, fail at
runtime or behave differently after upgrading. This includes:

- Removing, renaming or moving a public or protected class, interface, record, method, field, constant or enum value
- Changing a public or protected signature: parameter types, parameter order, return type, generic bounds, or adding
  checked exceptions
- Adding an abstract method to a public interface or abstract class that consumers implement or extend (add a `default`
  or concrete method instead)
- Making a class `final`, `sealed` or less visible, or making a non-null return value nullable
- Changing documented or relied-upon behavior: defaults, configuration names, session keys, error codes, claim or
  attribute names, or serialized formats (e.g. state stored in the session)
- Raising the minimum Curity SDK version (`compileOnly` is pinned to 11.0.0; do not use APIs from newer SDK versions),
  the Java version, or a dependency version in a way that changes the consumer's classpath
- Changing the public API of test fixtures (`CurityServerContainer`, `TestOAuthClient`, `MockCibaProvider`, etc.)

Evolve the API additively instead: add new classes, overloads or methods, and deprecate (`@Deprecated` with a pointer to
the replacement) rather than remove. Bug fixes that bring behavior in line with existing documentation are allowed, but
call them out in the commit message. If a task seems to require a breaking change, stop and ask the user.

Never use the `BREAKING CHANGE:` footer or a `!` in a commit header, since the release workflow would then publish a new
major version.

## Build and test

- **Build:** `./gradlew build`
- **Unit tests:** `./gradlew test`
- **Integration tests:** `./gradlew integrationTest` (requires Docker and a Curity license)
- **Publish locally:** `./gradlew publishToMavenLocal`

Java 21 is required (configured via Gradle toolchain).

## Verification

Always run `./gradlew build` to verify changes before committing. Specs under `src/test/groovy/.../integration`
(`CurityServerContainerIntegrationSpec`, `GraphQLClientIntegrationSpec`) run in the `integrationTest` task, which needs
Docker running and a Curity license; run them when changing `CurityServerContainer` or other container related fixtures.

## Main library packages

- **`jwt`, `introspection`, `attributes`** — JWT validation (configured key or JWKS URI), opaque token validation
  (RFC 7662) and typed attribute wrappers.
- **`oidc`** — `OpenIdDiscoveryManagedObject` (provider metadata, JWKS, endpoints), `UserInfoClient`,
  `IdTokenVerifier`.
- **`oauth`** — `CodeFlowClient`, `ClientCredentialsTokenSource` (cached, thread safe), `ClientAuthentication`
  (`client_secret_basic` / `client_secret_post`), `OAuthHttp` helpers and `OAuthEndpointException`.
- **`ciba`** — support for backchannel authenticators that delegate to an upstream CIBA provider:
  `AbstractCibaProxyHandler` (base `BackchannelAuthenticationHandler`), `CibaClient`, `CibaTokenResult`,
  `BackchannelRequestState` and `BackchannelRequestStateStore` (state persisted as JSON in the `SessionManager`).
- **`utils`** — `NullUtils`, `StringUtils`, `UriHelper`, `PkceHelper`.

## Key test fixtures

- **CurityServerContainer** — Testcontainers-based container with a factory builder pattern (
  `CurityServerContainer.withVersion("11.0")`). Supports multiple plugins, configuration files, and environment
  variables. The class is `final` with a private constructor.
- **TestOAuthClient** — OAuth 2.0 test client that drives the authorization code flow via a headless browser. Has a
  `defaultClient` factory with pre-configured credentials (`integration-test-client`/`integration-test-secret`).
- **HeadlessBrowser** — HtmlUnit 4.x-based headless browser for interacting with web pages in tests. Configured to trust
  all SSL certificates.
- **MockCibaProvider** — in-process OpenID Connect CIBA provider (JDK `HttpServer`) with discovery, JWKS, backchannel,
  token and userinfo endpoints, signed ID tokens and scripted token responses (`pending`, `slowDown`, `denied`,
  `expired`, `error`, `success`).
- **TestHttpClient** — SDK `HttpClient` implemented on the JDK HTTP client, for unit testing code against a real (mock)
  server instead of mocking request builder chains.
- **TestClock**, **TestSessionManager**, **TestJson** — controllable clock and simple implementations of the SDK
  `SessionManager` and `Json` services.

## Code conventions

- Java in the main library, Groovy/Spock for tests and fixtures. Braces on their own line (Allman style) in Java; follow
  `.editorconfig` (4 spaces, 120 columns).
- New files get the Apache 2.0 license header with the current year; do not change headers of existing files.
- Log PII (subjects, login hints, claims, tokens) only with the `MASK` marker.
- The SDK `Json` service and test implementations may throw checked exceptions from Groovy code; catch `Exception`, not
  only `RuntimeException`, where parse failures must be handled.

## Project structure

```
src/main/java/          — Main library source (Java)
src/testFixtures/groovy/ — Reusable test utilities (Groovy), published as test fixtures
src/test/groovy/         — Test specs (Groovy/Spock), not published
src/testFixtures/resources/ — Resources bundled with test fixtures (base-config.xml, etc.)
```

## Dependencies

- Curity Identity Server SDK (`compileOnly`, 11.0.0)
- jose4j for JWT/JSON handling
- Testcontainers for integration testing
- HtmlUnit 4.x for headless browser
- Spock for test framework

## Git

- Use [Conventional Commits](https://www.conventionalcommits.org/) (e.g., `feat:`, `fix:`, `refactor:`, `test:`,
  `docs:`, `build:`, `chore:`)
- Do not push unless explicitly asked
- Do not rewrite history (no force push, no amend of pushed commits, no interactive rebase of published branches)
- Create feature branches from `main` for new work
