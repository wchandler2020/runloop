# ADR 0006: Security baseline: stateless, deny by default, BCrypt

Date: 2026-12-23
Status: Accepted

## Context
Before adding the register endpoint (step 1.4b-2) and token auth (1.4c),
the backend needs Spring Security in place. Until now every endpoint was
open. The only client is a native mobile app, which sends credentials in
a header, not in browser cookies.

## Decision
- Spring Security (spring-boot-starter-security), configured in
  config/SecurityConfig.java
- Stateless sessions (SessionCreationPolicy.STATELESS): no HttpSession,
  no JSESSIONID cookie; clients will send a token on every request (1.4c)
- CSRF disabled: CSRF attacks rely on a browser sending cookies
  automatically, and we use no cookies
- Form login and HTTP Basic disabled: a native app has no login page, and
  Basic would send the password on every request
- Deny by default: only these are open, everything else requires
  authentication (anyRequest().authenticated()):
  - GET /actuator/health (health checks carry no credentials; shows only
    {"status":"UP"})
  - POST /api/auth/register (new users have no token yet; other methods
    on that path still need auth)
  - /error (Spring forwards errors there; without this a 400 would reach
    the client as 401)
- Unauthenticated requests get 401 via
  HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED). With form login and Basic
  both off, Spring's fallback entry point would answer 403 instead
- Passwords are hashed with BCryptPasswordEncoder (default strength 10),
  exposed as a PasswordEncoder bean

## Alternatives considered
- Session cookies: rejected. This is a mobile API, and server-side
  sessions tie a user to one server, so it doesn't scale horizontally
  without sticky sessions or a shared session store.
- Allow-by-default rules (open everything, lock down chosen paths):
  rejected. A new endpoint would be open by mistake until someone
  remembered to protect it.

## Consequences
- Every new endpoint is closed until it is opened in SecurityConfig on
  purpose.
- 401 means "not logged in" and 403 stays free for "logged in, but not
  allowed", so the app can tell them apart.
- SecurityConfigTest checks that health is public and an unknown
  /api path returns 401; a regression to 403 fails the build.
- Until 1.4c adds our own UserDetailsService, Spring Boot still logs a
  generated in-memory user's password at startup. It can't be used,
  because no login mechanism is enabled.
- Turning CSRF off is only safe while auth never uses cookies; adding
  cookie-based auth later would mean revisiting this ADR.
- BCrypt is slow on purpose (~tens of ms per hash), which limits brute
  force but adds that cost to every register and login.
