// Tailwind v3 config used by NativeWind. Colors live in global.css (CSS variables);
// this file only gives them Tailwind names, plus two spacing tokens for screen layout.
const { hairlineWidth } = require('nativewind/theme');

/** @type {import('tailwindcss').Config} */
module.exports = {
  // Files Tailwind scans for class names: screens (app/) and everything else (src/).
  content: ['./app/**/*.{ts,tsx}', './src/**/*.{ts,tsx}'],
  presets: [require('nativewind/preset')],
  theme: {
    extend: {
      // Names match React Native Reusables' components (bg-primary, text-muted-foreground, ...).
      colors: {
        background: 'hsl(var(--background))',
        foreground: 'hsl(var(--foreground))',
        primary: { DEFAULT: 'hsl(var(--primary))', foreground: 'hsl(var(--primary-foreground))' },
        secondary: { DEFAULT: 'hsl(var(--secondary))', foreground: 'hsl(var(--secondary-foreground))' },
        muted: { DEFAULT: 'hsl(var(--muted))', foreground: 'hsl(var(--muted-foreground))' },
        accent: { DEFAULT: 'hsl(var(--accent))', foreground: 'hsl(var(--accent-foreground))' },
        destructive: 'hsl(var(--destructive))',
        border: 'hsl(var(--border))',
        input: 'hsl(var(--input))',
        ring: 'hsl(var(--ring))',
      },
      borderRadius: {
        lg: 'var(--radius)',
        md: 'calc(var(--radius) - 2px)',
        sm: 'calc(var(--radius) - 4px)',
      },
      borderWidth: {
        hairline: hairlineWidth(),
      },
      // Layout conventions, on top of Tailwind's 4-pt scale (kept, the components rely on it):
      // p-screen / px-screen for a screen's outer padding, gap-field between form rows.
      // Font sizes stay Tailwind's (inlineRem 16, so text-base = 16); screens use the Text
      // component's variants (h1, h2, p, small, muted) rather than raw sizes.
      spacing: {
        screen: '1.5rem', // 24
        field: '1rem', // 16
      },
    },
  },
  plugins: [],
};
