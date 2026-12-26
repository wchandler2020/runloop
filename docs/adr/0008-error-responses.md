# ADR 0008: Error responses: RFC 9457 ProblemDetail with a field errors map

Date: 2026-12-26
Status: Accepted

## Context
After step 1.4b-2, errors went through Boot's default /error JSON
(timestamp, status, error, path). A failed validation returned 400 but
didn't say which field was wrong (open item in ADR 0007), so the mobile
app couldn't show a message next to the right input. The register
endpoint also had no automated tests yet.

## Decision
- All API errors use RFC 9457 ProblemDetail (application/problem+json):
  type, title, status, detail, instance, plus extra properties
- One GlobalExceptionHandler (@RestControllerAdvice) in package
  com.runloop.error, extending Spring's ResponseEntityExceptionHandler:
  - The base class already turns Spring MVC's standard errors (malformed
    JSON, wrong method, ...) into ProblemDetail
  - ResponseStatusException is handled by the base class too; its reason
    becomes "detail" (e.g. "Email already registered" on 409)
  - handleMethodArgumentNotValid is overridden to add an "errors" map of
    field -> message for @Valid failures
- When one field fails several rules (an empty password breaks @NotBlank
  and @Size), its messages are joined with "; " into one string
- No stack traces or exception messages in responses
- Unexpected exceptions are not handled here; they stay plain 500s
  through Boot's /error, so real bugs aren't disguised as client errors
- Tests:
  - Integration tests (AuthControllerTest: MockMvc + Testcontainers) run
    the whole stack against a real PostGIS. The users table is emptied
    before each test
  - Mockito unit tests (AuthServiceTest) cover the race handling from
    ADR 0007: users_email_key → 409, any other constraint → the
    original exception is rethrown

## Alternatives considered
- A custom error JSON shape: rejected. RFC 9457 is a standard that
  clients, HTTP libraries and tools already understand, and Spring
  supports it out of the box.
- Map<String, List<String>> for errors: rejected for now. One string per
  field is simpler for the app to show under an input. Can be changed
  later if the app needs each message separately.

## Consequences
- Closes the "400 doesn't say which field failed" item from ADR 0007:
  e.g. {"errors": {"email": "must be a well-formed email address"}}.
- Every API error has the same shape, so the app can parse errors with
  one code path.
- Messages are Hibernate Validator's English defaults; the app shows them
  as-is until we add custom messages or translation.
- When messages are joined, their order isn't guaranteed (the validator
  returns a set), so clients and tests must not rely on it.
- Errors outside Spring MVC are not ProblemDetail: the 401 from the
  security filter (ADR 0006) has an empty body, and unexpected 500s use
  Boot's default /error JSON.
- Integration tests need Docker and take a few seconds; unit tests run in
  milliseconds without Spring.
- AuthControllerTest lives in com.runloop because TestcontainersConfiguration
  is package-private; making it public would let tests sit next to their code.
