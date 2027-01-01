import { Text, View } from 'react-native';

// The "/" route, now styled only with theme tokens (6a-3c): if a color or size is
// off, fix it in global.css / tailwind.config.js, not here.
// The session and sign-in screens (6a-4, 6a-5) replace this placeholder.
export default function Home() {
  return (
    <View className="flex-1 justify-center gap-field bg-background p-screen">
      <Text className="text-3xl font-bold text-primary">Runloop</Text>
      <Text className="text-base text-foreground">Theme tokens are working.</Text>
      <Text className="text-sm text-muted-foreground">Muted text, for hints and captions.</Text>
      <Text className="text-sm text-destructive">Error text, for field messages.</Text>
      <View className="h-11 items-center justify-center rounded-md bg-primary">
        <Text className="text-base font-medium text-primary-foreground">A primary surface</Text>
      </View>
      <View className="h-10 justify-center rounded-md border border-input px-3">
        <Text className="text-base text-muted-foreground">An input-style border</Text>
      </View>
    </View>
  );
}
