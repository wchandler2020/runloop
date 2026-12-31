// Metro bundles the app. withNativeWind runs Tailwind on global.css when Metro starts
// and makes the generated styles available to className.
const { getDefaultConfig } = require('expo/metro-config');
const { withNativeWind } = require('nativewind/metro');

const config = getDefaultConfig(__dirname);

module.exports = withNativeWind(config, {
  input: './global.css',
  // 1rem = 16 px, as React Native Reusables assumes (NativeWind's own default is 14).
  inlineRem: 16,
  // Don't let Metro create nativewind-env.d.ts or edit tsconfig.json on start;
  // that type file is written and committed by hand (6a-3b).
  disableTypeScriptGeneration: true,
});
