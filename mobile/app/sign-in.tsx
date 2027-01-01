import * as React from 'react';
import { ActivityIndicator, KeyboardAvoidingView, Platform, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { ApiError } from '@/api';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Text } from '@/components/ui/text';
import { useSession } from '@/session';

// The "/sign-in" route, reachable only while signed out (see app/_layout.tsx).
export default function SignIn() {
  const { signIn } = useSession();
  const [email, setEmail] = React.useState('');
  const [password, setPassword] = React.useState('');
  const [submitting, setSubmitting] = React.useState(false);
  const [error, setError] = React.useState<ApiError | null>(null);

  async function submit() {
    if (submitting) return;
    setSubmitting(true);
    setError(null);
    try {
      // On success the session becomes 'signedIn' and Stack.Protected swaps this screen out.
      await signIn(email.trim(), password);
    } catch (e) {
      setError(e instanceof ApiError ? e : new ApiError(0, 'Something went wrong', undefined));
      setSubmitting(false);
    }
  }

  // A validation 400 explains itself under the fields; anything else (wrong password,
  // unreachable server) is one message above the button.
  const fieldErrors = error?.fieldErrors ?? {};
  const formMessage = error && Object.keys(fieldErrors).length === 0 ? error.message : null;

  return (
    <SafeAreaView className="flex-1 bg-background">
      <KeyboardAvoidingView className="flex-1" behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
        <ScrollView contentContainerClassName="flex-grow justify-center gap-field p-screen" keyboardShouldPersistTaps="handled">
          <View className="gap-2">
            <Text variant="h1" className="text-primary">
              Runloop
            </Text>
            <Text variant="muted" className="text-center">
              Sign in to record runs and join your group.
            </Text>
          </View>

          <View className="gap-2">
            <Label nativeID="email-label">Email</Label>
            <Input
              aria-labelledby="email-label"
              value={email}
              onChangeText={setEmail}
              placeholder="you@example.com"
              autoCapitalize="none"
              autoComplete="email"
              autoCorrect={false}
              keyboardType="email-address"
              textContentType="emailAddress"
              // "next" should move to the password field; that needs a ref, which Reusables' Input
              // can't take on RN 0.88 until its ref type is fixed (the step after 6a-4).
              returnKeyType="next"
              editable={!submitting}
            />
            {fieldErrors.email ? <Text className="text-sm text-destructive">{fieldErrors.email}</Text> : null}
          </View>

          <View className="gap-2">
            <Label nativeID="password-label">Password</Label>
            <Input
              aria-labelledby="password-label"
              value={password}
              onChangeText={setPassword}
              secureTextEntry
              autoComplete="current-password"
              textContentType="password"
              returnKeyType="go"
              onSubmitEditing={submit}
              editable={!submitting}
            />
            {fieldErrors.password ? <Text className="text-sm text-destructive">{fieldErrors.password}</Text> : null}
          </View>

          {formMessage ? (
            <Text className="text-center text-sm text-destructive" role="alert">
              {formMessage}
            </Text>
          ) : null}

          <Button size="lg" onPress={submit} disabled={submitting}>
            {submitting ? <ActivityIndicator className="text-primary-foreground" /> : <Text>Sign in</Text>}
          </Button>
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}
