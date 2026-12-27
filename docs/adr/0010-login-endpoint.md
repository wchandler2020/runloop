# ADR 0010: Login endpoint: identical 401s, dummy BCrypt hash

Date: 2026-12-26
Status: Accepted

## Context
Step 1.4c-2 adds POST /api/auth/login, which checks email and password
and returns a JWT from TokenService (ADR 0009). A login endpoint is the
easiest place for an attacker to learn which emails have accounts (user
enumeration), either from different error messages or from how long the
answer takes.

## Decision
- POST /api/auth/login takes {email, password} and returns 200 with
  {accessToken, tokenType: "Bearer", expiresIn} (expiresIn in seconds)
- AuthService.login normalizes the email with User.normalizeEmail, as
  register does, so WILL@X.COM logs in as will@x.com
- An unknown email and a wrong password get the identical answer: 401
  with detail "Invalid email or password", byte-for-byte the same body
- Timing: the constructor makes one dummy BCrypt hash at startup, from a
  random password, with the same PasswordEncoder (same cost) as real
  hashes. An unknown email is checked against it, so both paths run
  BCrypt and take about the same time
- A missing user always fails, whatever BCrypt returns for the dummy hash
  (user.isEmpty() || !passwordMatches)
- A password over 72 bytes gets the same 401 before BCrypt runs:
  registration never accepts one, and BCrypt would throw (a 500)
- LoginRequest has only @NotBlank, no @Email or @Size, so no 400 can
  reveal anything about an account; every other bad login is the same 401
- expiresIn comes from TokenService.ttl(), so the token lifetime has one
  source of truth (jwt.ttl, read only by TokenService)
- POST /api/auth/login is permitted in SecurityConfig

## Alternatives considered
- Different messages for "no such email" and "wrong password": rejected.
  They make it easy to check a list of emails for accounts.
- Skipping BCrypt for unknown emails: rejected. Unknown emails would
  answer in ~2 ms instead of ~70 ms, so the timing would reveal the same
  thing the identical message hides.
- A hard-coded dummy hash: rejected. If the BCrypt cost changes, a fixed
  hash would no longer take the same time as real ones.
- AuthService reading jwt.ttl itself for expiresIn: rejected. Two classes
  would own the same setting.

## Consequences
- Login no longer reveals which emails have accounts, by message or by
  timing (to within the noise of a DB lookup).
- Gap: register's 409 "Email already registered" (ADR 0007) still reveals
  that an email is registered. Login is protected; registration isn't yet.
- No rate limiting yet, so passwords can be guessed as fast as BCrypt
  allows (~70 ms per attempt per thread).
- Startup is ~70 ms slower, from making the dummy hash once.
- The timing protection is tested in AuthServiceTest (BCrypt runs for an
  unknown email); the identical body is tested in AuthControllerTest.
