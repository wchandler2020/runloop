import { StyleSheet, Text, View } from 'react-native';

// The "/" route. A placeholder until the session and sign-in screens exist (6a-4, 6a-5);
// 6a-3 restyles it with NativeWind and replaces this StyleSheet.
export default function Home() {
  return (
    <View style={styles.container}>
      <Text style={styles.title}>Runloop</Text>
      <Text>Expo Router is working.</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 8 },
  title: { fontSize: 24, fontWeight: 'bold' },
});
