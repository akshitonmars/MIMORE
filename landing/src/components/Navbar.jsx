import { useEffect, useState } from 'react';
import { Download, Menu, Moon, Sun, X } from 'lucide-react';

const NAV_LINKS = [
  { label: 'Film', href: '#film' },
  { label: 'Apps', href: '#apps' },
  { label: 'How it works', href: '#how' },
  { label: 'Privacy', href: '#privacy' },
  { label: 'Plans', href: '#plans' },
];

export default function Navbar({ isDark, onToggleTheme, release }) {
  const [scrolled, setScrolled] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 18);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  return (
    <header className="fixed inset-x-0 top-0 z-50 px-4 pt-3 sm:px-6 sm:pt-4">
      <div
        className={`mx-auto flex max-w-6xl items-center justify-between rounded-2xl px-4 py-2.5 transition-all duration-200 sm:px-5 ${
          scrolled
            ? 'border border-[var(--dock-border)] bg-[var(--dock-surface)] shadow-[0_8px_30px_-14px_rgba(25,24,21,0.18)] backdrop-blur-xl'
            : 'border border-transparent bg-transparent'
        }`}
      >
        <a href="#top" className="group flex items-center gap-2.5 text-ink focus:outline-none">
          <span
            className="mimore-mark-mask h-6 w-6 text-accent transition-transform duration-200 group-hover:scale-105"
            aria-hidden="true"
          />
          <span className="font-serif text-[21px] font-medium leading-none tracking-[-0.02em]">
            Mimore
          </span>
        </a>

        <nav className="hidden items-center gap-7 md:flex" aria-label="Primary">
          {NAV_LINKS.map((item) => (
            <a
              key={item.href}
              href={item.href}
              className="text-[13.5px] font-medium text-inkMuted transition-colors hover:text-ink"
            >
              {item.label}
            </a>
          ))}
        </nav>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={onToggleTheme}
            className="flex h-9 w-9 items-center justify-center rounded-xl border border-line bg-surface/80 text-inkMuted transition-colors hover:text-ink"
            aria-label={isDark ? 'Switch to sunlit light theme' : 'Switch to warm dark theme'}
            title={isDark ? 'Sunlit paper (Light)' : 'Warm obsidian (Dark)'}
          >
            {isDark ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
          </button>

          <a
            href="#download"
            className="hidden items-center gap-1.5 rounded-xl bg-accent px-3.5 py-2 text-[13px] font-semibold text-onAccent transition-transform hover:opacity-95 active:scale-[0.98] sm:inline-flex"
          >
            <Download className="h-3.5 w-3.5" />
            <span>v{release.versionName}</span>
          </a>

          <button
            type="button"
            onClick={() => setMenuOpen((prev) => !prev)}
            className="flex h-9 w-9 items-center justify-center rounded-xl border border-line bg-surface/80 text-ink md:hidden"
            aria-label="Toggle navigation menu"
            aria-expanded={menuOpen}
          >
            {menuOpen ? <X className="h-4 w-4" /> : <Menu className="h-4 w-4" />}
          </button>
        </div>
      </div>

      {menuOpen && (
        <div className="paper-card mx-auto mt-2 max-w-6xl rounded-2xl p-3 md:hidden">
          <nav className="flex flex-col gap-1" aria-label="Mobile">
            {NAV_LINKS.map((item) => (
              <a
                key={item.href}
                href={item.href}
                onClick={() => setMenuOpen(false)}
                className="rounded-xl px-3.5 py-2.5 text-[14.5px] font-medium text-ink transition-colors hover:bg-well"
              >
                {item.label}
              </a>
            ))}
            <a
              href="#download"
              onClick={() => setMenuOpen(false)}
              className="mt-1 flex items-center justify-center gap-2 rounded-xl bg-accent px-4 py-2.5 text-[14px] font-semibold text-onAccent"
            >
              <Download className="h-4 w-4" />
              <span>Download APK · v{release.versionName}</span>
            </a>
          </nav>
        </div>
      )}
    </header>
  );
}
