// The root layout: wraps every screen in app/. Imported once here, global.css makes
// Tailwind's styles available to className in the whole app.
import '../global.css';

import { Stack } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';

import { Button } from '@/components/ui/button';
import { Text } from '@/components/ui/text';
import { SessionProvider, useSession } from '@/session';

export default function RootLayout() {
  return (
    <SessionProvider>
      <RootNavigator />
    </SessionProvider>
  );
}

function RootNavigator() {
  const session = useSession();

  // Launch check still running (reading the token, calling /api/me).
  if (session.status === 'loading') {
    return (
      <View className="flex-1 items-center justify-center bg-background">
        <ActivityIndicator size="large" className="text-primary" />
      </View>
    );
  }

  // The launch check couldn't reach a verdict (see restoreSession in src/session.tsx).
  if (session.status === 'unavailable') {
    return (
      <View className="flex-1 justify-center gap-field bg-background p-screen">
        <Text variant="h3" className="text-center">
          Can&apos;t reach Runloop
        </Text>
        <Text variant="muted" className="text-center">
          {session.message}
        </Text>
        <Button size="lg" onPress={session.retry}>
          <Text>Try again</Text>
        </Button>
      </View>
    );
  }

  // Only one group is reachable at a time. redirectTo replaces a screen that is no longer
  // allowed (e.g. after sign-in or sign-out) in the same render, so back-swipes can't reach it.
  const signedIn = session.status === 'signedIn';
  return (
    <Stack screenOptions={{ headerShown: false }}>
      <Stack.Protected guard={signedIn} redirectTo="sign-in">
        <Stack.Screen name="index" />
      </Stack.Protected>
      <Stack.Protected guard={!signedIn} redirectTo="index">
        <Stack.Screen name="sign-in" />
      </Stack.Protected>
    </Stack>
  );
}
