# ADR 0009: JWT access tokens: HS256, sub = user UUID, 7-day lifetime

Date: 2026-12-26
Status: Accepted

## Context
Users can register (ADR 0007), but nothing issues or checks tokens yet.
ADR 0006 made the API stateless, so the mobile app needs a token it can
send with every request. This step (1.4c-1) builds the token machinery:
signing, verifying and issuing. The login endpoint and turning on token
auth in SecurityConfig come in 1.4c-2.

## Decision
- JWT access tokens via Spring Security's built-in support: the
  spring-boot-starter-security-oauth2-resource-server starter (Nimbus).
  This is the Boot 4 name; spring-boot-starter-oauth2-resource-server is
  deprecated
- HS256 (HMAC-SHA256) with one shared secret that both signs and verifies:
  - Read as jwt.secret=${JWT_SECRET} from the repo-root .env, the same
    way as POSTGRES_PASSWORD (ADR 0003)
  - Must be at least 32 bytes (256 bits); JwtConfig.hmacKey checks this
    at startup, so a weak secret stops the app instead of failing at the
    first login
- JwtConfig provides the beans:
  - JwtEncoder: NimbusJwtEncoder.withSecretKey(...)
  - JwtDecoder: NimbusJwtDecoder.withSecretKey(...), which checks the
    signature, exp/nbf (60 s clock skew) and iss = "runloop"
- Claims are only:
  - sub = the user's UUID (as a string)
  - iss = "runloop"
  - iat = issue time
  - exp = iat + jwt.ttl
- jwt.ttl defaults to 7d (a Spring Duration; 12h, 30m etc. also work)
- TokenService.issue(User) sets the JWS header to HS256 explicitly,
  because NimbusJwtEncoder's default header is RS256, which an HMAC key
  can't sign
- Tests use a test-only secret in src/test/resources/config/
  application.properties. Boot loads it on top of the main
  application.properties, so tests keep every other setting and never
  depend on .env

## Alternatives considered
- RS256 key pair (private key signs, public key verifies): rejected for
  now. Only one service signs and verifies tokens; a key pair pays off
  when other services must verify without being able to issue.
- Email as sub: rejected. Email can change, which would leave old tokens
  pointing at the wrong account or none, and it is personal data in a
  payload anyone can read.
- Short-lived access tokens plus refresh tokens: deferred. Simpler to
  start with one long-lived token; revisit before launch.

## Consequences
- No revocation yet: a stolen token works until it expires, up to
  7 days. Logout only deletes the token on the device. Refresh tokens or
  a deny-list would fix this.
- The payload is Base64URL-encoded, not encrypted, so anyone holding a
  token can read it. Nothing personal (email, display name) goes in it.
- Changing JWT_SECRET logs every user out, because all existing tokens
  fail verification. This is also the emergency way to revoke all tokens.
- Anyone with JWT_SECRET can mint tokens for any user, so it must be
  treated like the DB password.
- Verifying a token needs no DB lookup; checking that the user still
  exists is a separate choice for 1.4c-2.
- The JwtDecoder bean is not used by any request yet; 1.4c-2 wires it
  into SecurityConfig with oauth2ResourceServer.
- Supersedes ADR 0006's consequence about the generated password: Spring
  Boot no longer creates the in-memory default user or logs "Using
  generated security password", because the resource-server starter is
  on the classpath. This happened in 1.4c-1a, before any
  UserDetailsService was added.
