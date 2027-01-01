import { Text, View } from 'react-native';

// The "/" route. Go/no-go check for NativeWind in Expo Go (6a-3b): plain Tailwind classes,
// deliberately loud so it's obvious on the phone. 6a-3c switches to the theme's colors.
// The white square is h-10 w-10: 40 x 40 points if inlineRem 16 works (35 if it fell back to 14).
export default function Home() {
  return (
    <View className="flex-1 items-center justify-center gap-3 bg-blue-600 p-6">
      <Text className="text-3xl font-bold text-white">Runloop</Text>
      <Text className="text-base text-blue-100">NativeWind is working.</Text>
      <View className="h-10 w-10 rounded-md bg-white" />
    </View>
  );
}
