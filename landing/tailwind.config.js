/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,jsx}'],
  darkMode: 'class',
  theme: {
    extend: {
      fontFamily: {
        serif: ['Newsreader', 'Georgia', 'serif'],
        sans: ['Figtree', '-apple-system', 'BlinkMacSystemFont', 'Segoe UI', 'sans-serif'],
        mono: ['"IBM Plex Mono"', 'ui-monospace', 'SFMono-Regular', 'monospace'],
      },
      colors: {
        canvas: 'var(--bg)',
        canvasTop: 'var(--bg-top)',
        well: 'var(--bg-secondary)',
        surface: 'var(--surface)',
        elevated: 'var(--surface-elevated)',
        ink: 'var(--ink)',
        inkMuted: 'var(--ink-secondary)',
        inkFaint: 'var(--ink-muted)',
        accent: 'var(--accent)',
        onAccent: 'var(--on-accent)',
        accentSubtle: 'var(--accent-subtle)',
        line: 'var(--border)',
        hairline: 'var(--hairline)',
        statusGreen: 'var(--success)',
        statusGreenSubtle: 'var(--success-subtle)',
        statusWarn: 'var(--warning)',
        statusDanger: 'var(--danger)',
      },
      boxShadow: {
        paper: '0 1px 2px rgba(25, 24, 21, 0.04), 0 12px 32px rgba(25, 24, 21, 0.06)',
        film: '0 24px 64px -20px rgba(25, 24, 21, 0.22), 0 2px 6px rgba(25, 24, 21, 0.06)',
      },
    },
  },
  plugins: [],
};
