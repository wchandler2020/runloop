import * as React from 'react';

import { ApiError, login, me, type User } from '@/api';
import { clearToken, getToken, saveToken } from '@/tokenStore';

/**
 * Who is using the app. The root layout shows a spinner for 'loading', a retry screen for
 * 'unavailable', and otherwise lets Stack.Protected pick the signed-in or signed-out screens.
 */
export type SessionState =
  | { status: 'loading' }
  | { status: 'signedOut' }
  | { status: 'signedIn'; user: User; token: string }
  | { status: 'unavailable'; message: string };

export type Session = SessionState & {
  /** Logs in, loads the profile, stores the token. Throws ApiError for the screen to show. */
  signIn(email: string, password: string): Promise<void>;
  /** Forgets the token on this phone only: no revocation on the backend yet (ADR 0009, 0011). */
  signOut(): Promise<void>;
  /** Runs the launch check again (from the 'unavailable' screen). */
  retry(): void;
};

const SessionContext = React.createContext<Session | null>(null);

/** The launch check: is there a token, and does the backend still accept it? */
async function restoreSession(): Promise<SessionState> {
  let token: string | null;
  try {
    token = await getToken();
  } catch {
    // The Keychain/Keystore couldn't be read: nothing to restore, so sign in again.
    return { status: 'signedOut' };
  }
  if (!token) return { status: 'signedOut' };

  try {
    const user = await me(token);
    return { status: 'signedIn', user, token };
  } catch (e) {
    // 401: expired, tampered, signed with an old secret, or the user was deleted. The token is
    // useless, so forget it. (An empty-body 401 and "User no longer exists" both land here.)
    if (e instanceof ApiError && e.status === 401) {
      await clearToken();
      return { status: 'signedOut' };
    }
    // Only a 401 (handled above) proves the token is bad. On status 0 (no connection,
    // timeout) or 5xx it's probably still valid, so KEEP it and let the user retry.
    if (e instanceof ApiError) {
      // In development, show the URL tried, so a wrong IP in .env is easy to spot.
      const message = __DEV__ && e.status === 0 && e.detail ? `${e.message} (${e.detail})` : e.message;
      return { status: 'unavailable', message };
    }
    return { status: 'unavailable', message: 'Something went wrong. Please try again.' };
  }
}

export function SessionProvider({ children }: { children: React.ReactNode }) {
  const [state, setState] = React.useState<SessionState>({ status: 'loading' });

  const restore = React.useCallback(() => {
    setState({ status: 'loading' });
    restoreSession()
      .then(setState)
      // restoreSession only rejects if clearToken() fails in the 401 branch (a keychain write
      // error). The token was already rejected by the backend, so end signed out, not on a spinner.
      .catch(() => setState({ status: 'signedOut' }));
  }, []);

  React.useEffect(() => {
    restore();
  }, [restore]);

  const signIn = React.useCallback(async (email: string, password: string) => {
    const { accessToken } = await login(email, password);
    const user = await me(accessToken);
    // Stored only once the backend has accepted it, so a half-finished sign-in leaves no token.
    await saveToken(accessToken);
    setState({ status: 'signedIn', user, token: accessToken });
  }, []);

  const signOut = React.useCallback(async () => {
    await clearToken();
    setState({ status: 'signedOut' });
  }, []);

  const session = React.useMemo<Session>(
    () => ({ ...state, signIn, signOut, retry: restore }),
    [state, signIn, signOut, restore],
  );

  return <SessionContext.Provider value={session}>{children}</SessionContext.Provider>;
}

export function useSession(): Session {
  const session = React.useContext(SessionContext);
  if (!session) throw new Error('useSession must be used inside <SessionProvider>');
  return session;
}
