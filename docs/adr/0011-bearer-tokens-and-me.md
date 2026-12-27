# ADR 0011: Bearer tokens on protected endpoints, and GET /api/me

Date: 2026-12-26
Status: Accepted

## Context
After ADR 0010 the app can get a token, but no endpoint accepts one:
every protected request was simply 401. Step 1.4d makes Spring Security
verify the token on each request and adds the first protected endpoint,
GET /api/me, which returns the caller's own profile.

## Decision
- SecurityConfig enables oauth2ResourceServer(o -> o.jwt(...)), which uses
  our JwtDecoder bean (ADR 0009) to check the signature, exp/nbf and
  iss = "runloop" on every "Authorization: Bearer <token>" request
- Deny by default is unchanged; only health, register, login and /error
  are open
- The resource server's BearerTokenAuthenticationEntryPoint answers every
  401 with a WWW-Authenticate: Bearer header (RFC 6750):
  - no token: WWW-Authenticate: Bearer ...
  - bad or expired token: Bearer error="invalid_token",
    error_description="..."
  This supersedes ADR 0006's decision to use HttpStatusEntryPoint (plain
  401, no header), which is removed. The resource server's entry point
  also prevents the 403 fallback that ADR 0006 worked around
- Spring Security 7.2 also adds resource_metadata="<host>/.well-known/
  oauth-protected-resource" (RFC 9728) to that header. Kept as the
  default: the URL isn't served (it returns 401), but the mobile app
  ignores the parameter
- GET /api/me (UserController, com.runloop.user):
  - reads sub from the authenticated Jwt and loads the user by UUID
  - returns the UserResponse shape (id, email, displayName, createdAt)
  - returns 401 "User no longer exists" (ProblemDetail) if the account
    was deleted after the token was issued; 401 rather than 404, so the
    app treats it as "sign in again"
  - a plain read, so it uses UserRepository directly without a service
- UserResponse moved from a record inside AuthController to
  com.runloop.user.UserResponse, so dependencies point one way
  (auth → user) with no cycle
- Tests (MeEndpointTest) use real tokens from /api/auth/login, with no
  spring-security-test:
  - no token, tampered payload (another real user's id with the original
    signature), wrong secret and expired token: all 401 with
    error="invalid_token", proving the filter rejected them
  - valid token: 200 with the caller's own email
  - valid token for a deleted user: 401 from the controller, with no
    WWW-Authenticate header

## Alternatives considered
- Keeping HttpStatusEntryPoint for all 401s (plain, no header): rejected.
  Not standard, and the app couldn't tell "expired" from "never signed in".
- Keeping it only for "no token": rejected. Two different 401 styles
  depending on which part of Spring answered.
- Removing resource_metadata or serving the metadata endpoint: rejected
  for now. Extra configuration, or a new public endpoint, for a feature
  the app doesn't use.
- Importing AuthController.UserResponse from com.runloop.user: rejected.
  It creates a package cycle between auth and user.

## Consequences
- Gotcha: a request carrying an invalid token gets 401 even on open
  endpoints (login, register, health). The app must not send an old
  token to login or register.
- error_description tells the caller why a token failed (e.g. "Jwt
  expired at ..."). That helps the app and reveals nothing secret.
- Checking a token needs no DB lookup; /api/me does one, because it needs
  the profile anyway. Other endpoints will trust the token without
  checking that the user still exists, until revocation is added (ADR 0009).
- The advertised resource_metadata URL returns 401; generic OAuth2 tools
  that follow it get nothing useful.
- Tokens issued before a user is deleted still pass the filter until
  they expire; only endpoints that load the user notice.
- Tests use the Testcontainers DB and the test-only secret
  (src/test/resources/config/), so they never depend on .env.
