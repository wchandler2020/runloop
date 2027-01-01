// The root layout: wraps every screen in app/. Imported once here, global.css makes
// Tailwind's styles available to className in the whole app.
import '../global.css';

import { Stack } from 'expo-router';

export default function RootLayout() {
  // No header for now; the session and the sign-in screens (6a-4, 6a-5) set up the navigation.
  return <Stack screenOptions={{ headerShown: false }} />;
}
