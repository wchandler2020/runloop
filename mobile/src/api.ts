// Expo's types declare `process.env` (normally via the generated, git-ignored expo-env.d.ts,
// which only `expo start` creates; referenced here so `tsc` works on a fresh checkout).
/// <reference types="expo/types" />

// HTTP client for the Runloop backend. Plain fetch, no React Native imports, so this
// file only depends on the URL in EXPO_PUBLIC_API_URL (see .env.example).

// Expo inlines EXPO_PUBLIC_* only when written out in full like this (no process.env[key]).
const rawBaseUrl = process.env.EXPO_PUBLIC_API_URL;
if (!rawBaseUrl) {
  throw new Error(
    'EXPO_PUBLIC_API_URL is not set. Copy mobile/.env.example to mobile/.env, ' +
      'set your Mac\'s LAN IP, then restart with: npx expo start --clear',
  );
}
const BASE_URL = rawBaseUrl.replace(/\/+$/, '');

// A hung backend must not leave a spinner forever.
const TIMEOUT_MS = 10_000;

// Shapes returned by the backend (AuthController, UserResponse).
export type User = { id: string; email: string; displayName: string; createdAt: string };
export type LoginResult = { accessToken: string; tokenType: string; expiresIn: number };

/**
 * Every failed call throws this, so screens handle errors in one way.
 * status 0 means no HTTP response at all (unreachable, timeout).
 * fieldErrors is the ProblemDetail "errors" map (field -> message), {} when absent.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly title: string;
  readonly detail: string | undefined;
  readonly fieldErrors: Record<string, string>;

  constructor(status: number, title: string, detail: string | undefined, fieldErrors: Record<string, string> = {}) {
    super(detail ?? title);
    this.name = 'ApiError';
    this.status = status;
    this.title = title;
    this.detail = detail;
    this.fieldErrors = fieldErrors;
  }
}

/**
 * Turns a non-2xx response into an ApiError. The backend answers errors in three shapes:
 *  1. ProblemDetail (application/problem+json), from GlobalExceptionHandler (ADR 0008):
 *     {"type","title","status","detail","instance"} plus, on validation failures,
 *     "errors": {"email": "must be a well-formed email address", ...}
 *     e.g. 400 on register, 401 "Invalid email or password", 409 "Email already registered",
 *     401 "User no longer exists" from /api/me.
 *  2. An EMPTY body: the security filter's 401 for a missing, bad or expired token (ADR 0011).
 *     The reason is only in the WWW-Authenticate header (error="invalid_token", ...).
 *  3. Spring Boot's /error JSON on an unexpected 500: {"timestamp","status","error","path"}.
 */
async function toApiError(res: Response): Promise<ApiError> {
  // Read the body ONCE, as text; res.json() would crash on the empty 401 body.
  let body: Record<string, unknown> = {};
  try {
    const text = await res.text();
    const parsed = text ? JSON.parse(text) : null;
    if (parsed && typeof parsed === 'object') body = parsed as Record<string, unknown>;
  } catch {
    // Empty or not JSON: keep body = {}
  }

  // Shape 2: the security filter's empty 401 (bad or expired token).
  if (res.status === 401 && typeof body.title !== 'string') {
    return new ApiError(401, 'Please sign in again', undefined);
  }

  // Shape 3 (and any other 5xx): never show server internals to the user.
  if (res.status >= 500) {
    return new ApiError(res.status, 'Something went wrong on our side. Please try again.', undefined);
  }

  // Shape 1: ProblemDetail (falls back to /error's "error" field if there's no "title").
  const title =
    typeof body.title === 'string' ? body.title :
    typeof body.error === 'string' ? body.error : 'Request failed';
  const detail = typeof body.detail === 'string' ? body.detail : undefined;
  const errors = body.errors;
  const fieldErrors =
    errors && typeof errors === 'object' && !Array.isArray(errors)
      ? (errors as Record<string, string>)
      : {};

  return new ApiError(res.status, title, detail, fieldErrors);
}

type RequestOptions = { method?: 'GET' | 'POST'; body?: unknown; token?: string };

async function request<T>(path: string, { method = 'GET', body, token }: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  // Only calls that pass a token send one: a stale token would turn login/register into 401 (ADR 0011).
  if (token) headers.Authorization = `Bearer ${token}`;

  // One timeout for the whole call: connecting, the headers AND reading the body.
  // The timer is cleared only in the outer finally, after the body has been read.
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  try {
    let res: Response;
    try {
      res = await fetch(BASE_URL + path, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
      });
    } catch (e) {
      // No response at all: wrong IP, different Wi-Fi, backend stopped, firewall, or the timeout.
      throw noResponse(e);
    }

    if (!res.ok) throw await toApiError(res);

    try {
      return (await res.json()) as T;
    } catch (e) {
      // The body stalled past the timeout, or a 2xx that isn't JSON (e.g. a Wi-Fi login
      // page answering 200 with HTML): still an ApiError, never a raw SyntaxError.
      if (isAbort(e)) throw noResponse(e);
      throw new ApiError(res.status, 'Unexpected response from the server', undefined);
    }
  } finally {
    clearTimeout(timer);
  }
}

function isAbort(e: unknown): boolean {
  return e instanceof Error && e.name === 'AbortError';
}

// status 0: no usable response (unreachable, or the timeout fired). detail names the URL tried.
function noResponse(e: unknown): ApiError {
  return new ApiError(0, isAbort(e) ? 'The server took too long to answer' : "Can't reach the server", BASE_URL);
}

/** POST /api/auth/register: 201 with the new user. Returns no token; log in afterwards. */
export function register(email: string, password: string, displayName: string): Promise<User> {
  return request<User>('/api/auth/register', { method: 'POST', body: { email, password, displayName } });
}

/** POST /api/auth/login: the access token (expiresIn is in seconds). */
export function login(email: string, password: string): Promise<LoginResult> {
  return request<LoginResult>('/api/auth/login', { method: 'POST', body: { email, password } });
}

/** GET /api/me: the signed-in user's profile. 401 means the token is no longer usable. */
export function me(token: string): Promise<User> {
  return request<User>('/api/me', { token });
}
