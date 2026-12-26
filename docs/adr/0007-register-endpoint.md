# ADR 0007: Register endpoint: validation, 409 on duplicates, race handling

Date: 2026-12-26
Status: Accepted

## Context
Step 1.4b-2 adds the first real endpoint, POST /api/auth/register, on top
of the security baseline (ADR 0006) and the users table (ADR 0005).
Needed to decide what the response contains, where the rules live, how
input is checked, and what happens when an email is already taken,
including when two requests for the same email arrive at the same time.

## Decision
- POST /api/auth/register returns 201 Created with a UserResponse:
  id, email, displayName, createdAt. The record has no hash field, so the
  password hash can't be serialized by accident. No Location header yet,
  because there is no GET /api/users/{id} to point to
- AuthController handles HTTP: JSON in and out, status codes, @Valid.
  AuthService holds the rules and knows nothing about JSON
- Validation on RegisterRequest:
  - email: @NotBlank @Email
  - password: @NotBlank @Size(min = 8, max = 72)
  - displayName: @NotBlank @Size(max = 50); stored stripped
- The service also checks the password is at most 72 BYTES in UTF-8.
  BCrypt in Spring Security 7.2 throws IllegalArgumentException past
  72 bytes, and @Size counts characters, so multi-byte characters
  (é, emoji) could pass @Size and cause a 500. Too long → 400
- Email is passed through User.normalizeEmail (strip + lowercase,
  ADR 0005) before the duplicate check, so WILL@x.com and will@x.com
  are the same account
- A duplicate email returns 409 Conflict:
  - The usual case is caught by findByEmail before saving
  - The race (two requests pass the check at the same time) is caught
    when the INSERT fails: a DataIntegrityViolationException whose cause
    is Hibernate's ConstraintViolationException naming users_email_key
    also returns 409
  - Any other integrity violation is rethrown, so real bugs stay visible
    as 500s
- The service uses saveAndFlush and is not @Transactional, so the INSERT
  runs inside the try. Inside a transaction, a plain save() would delay
  the INSERT to commit, after the method returns, where the catch can't
  see it. The flush also reads back created_at, which Postgres sets

## Alternatives considered
- Catching every DataIntegrityViolationException as 409: rejected. It
  would report unrelated bugs (a NOT NULL or CHECK violation) as "email
  already registered" and hide them.
- A generic "registration failed" response for duplicates, so the API
  doesn't reveal which emails have accounts (user enumeration): rejected
  for now. Users couldn't tell why sign-up failed. Revisit if abuse
  appears.

## Consequences
- 409 tells anyone that an email is registered (user enumeration).
  Accepted for now; rate limiting or a generic response are the options
  if this is abused.
- 400 responses don't yet say which field failed; Boot's default error
  JSON leaves out validation details. To be fixed in 1.4b-3.
- The race handling depends on the constraint name users_email_key
  (Postgres's default name for the UNIQUE in V2). If a migration renames
  it, the race would return 500 instead of 409; tests in 1.4b-3 should
  cover this.
- AuthService imports a Hibernate exception class, so it is tied to
  Hibernate as the JPA provider. That's acceptable, because Spring Data
  JPA already uses Hibernate under the hood.
- The duplicate check and the save are two separate short transactions.
  The unique constraint, not the check, is what guarantees one account
  per email.
- Every registration pays the BCrypt cost (strength 10, ADR 0006).
