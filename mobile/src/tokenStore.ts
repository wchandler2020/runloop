import * as SecureStore from 'expo-secure-store';

// The access token lives in the iOS Keychain / Android Keystore, never in AsyncStorage
// (plain, unencrypted storage). One key, one token: signing in again overwrites it.
const TOKEN_KEY = 'runloop.accessToken';

export function getToken(): Promise<string | null> {
  return SecureStore.getItemAsync(TOKEN_KEY);
}

export function saveToken(token: string): Promise<void> {
  return SecureStore.setItemAsync(TOKEN_KEY, token);
}

// Logout only forgets the token on this phone. The backend has no revocation yet
// (ADR 0009, 0011): the token itself stays valid until it expires (jwt.ttl, 7 days).
export function clearToken(): Promise<void> {
  return SecureStore.deleteItemAsync(TOKEN_KEY);
}
