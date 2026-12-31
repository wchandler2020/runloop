// Babel turns our TypeScript/JSX into JavaScript for Metro.
// - babel-preset-expo: Expo's defaults (also adds the react-native-worklets plugin Reanimated needs).
// - jsxImportSource 'nativewind': JSX goes through NativeWind, which turns className into styles.
// - nativewind/babel: NativeWind's own transforms.
module.exports = function (api) {
  api.cache(true);
  return {
    presets: [['babel-preset-expo', { jsxImportSource: 'nativewind' }], 'nativewind/babel'],
  };
};
