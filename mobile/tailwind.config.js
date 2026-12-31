// Tailwind v3 config used by NativeWind. Minimal for now: the theme tokens
// (colors, spacing) are added in 6a-3c.
/** @type {import('tailwindcss').Config} */
module.exports = {
  // Files Tailwind scans for class names: screens (app/) and everything else (src/).
  content: ['./app/**/*.{ts,tsx}', './src/**/*.{ts,tsx}'],
  presets: [require('nativewind/preset')],
  theme: {
    extend: {},
  },
  plugins: [],
};
