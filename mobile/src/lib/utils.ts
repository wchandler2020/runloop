import { clsx, type ClassValue } from 'clsx';
import { extendTailwindMerge } from 'tailwind-merge';

// tailwind-merge only knows Tailwind's built-in scale. Our spacing tokens from
// tailwind.config.js (theme.extend.spacing) must be registered, or cn('gap-field', 'gap-2')
// keeps both classes and the winner depends on stylesheet order. Add new spacing tokens here too.
const twMerge = extendTailwindMerge({
  extend: {
    theme: {
      spacing: ['screen', 'field'],
    },
  },
});

/**
 * Joins class names and resolves Tailwind conflicts, so a className passed to a component
 * overrides the component's own classes: cn('px-4 text-base', 'px-2') -> 'text-base px-2'.
 * clsx handles conditionals (cn('a', isError && 'text-destructive')); tailwind-merge (2.x, the
 * Tailwind v3 line) drops the earlier of two conflicting classes. Used by the Reusables components.
 */
export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}
