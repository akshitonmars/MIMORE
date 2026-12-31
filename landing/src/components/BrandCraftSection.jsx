import { BRAND_ASSETS } from '../data/mimoreData';

const SWATCHES = [
  { name: 'Sunlit Paper', hex: '#F3F0E9', text: '#191815' },
  { name: 'Ivory Surface', hex: '#FFFEFA', text: '#191815' },
  { name: 'Studio Orange', hex: '#C8551E', text: '#FFFEFA' },
  { name: 'Warm Obsidian', hex: '#161513', text: '#F2EFE9' },
  { name: 'Warm Amber', hex: '#EB844B', text: '#1B100A' },
];

export default function BrandCraftSection() {
  return (
    <section className="border-t border-line py-20 sm:py-24">
      <div className="mx-auto max-w-6xl px-4 sm:px-6">
        <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-end">
          <div className="max-w-xl">
            <p className="font-mono text-[11.5px] font-medium uppercase tracking-[0.14em] text-accent">
              Craft &amp; identity
            </p>
            <h2 className="mt-3 font-serif text-[clamp(2rem,4vw,2.75rem)] font-medium leading-[1.1] tracking-[-0.025em] text-ink">
              Calm like stationery. Native to Android.
            </h2>
          </div>
          <p className="max-w-sm text-[14px] leading-[1.55] text-inkMuted">
            Built directly with Mimore&rsquo;s actual app icons, splash artwork, and bundled
            typefaces — Newsreader, Figtree, and IBM Plex Mono.
          </p>
        </div>

        {/* All 6 real app brand assets */}
        <div className="mt-10 grid grid-cols-2 gap-3.5 sm:grid-cols-3 lg:grid-cols-6">
          {BRAND_ASSETS.map((asset) => {
            const tileBg =
              asset.bg === 'obsidian'
                ? 'bg-[#161513] border-[#2e2d28]'
                : asset.bg === 'dark'
                  ? 'bg-[#201f1c] border-[#2e2d28]'
                  : asset.bg === 'paper'
                    ? 'bg-[#fffefa] border-line'
                    : 'bg-[#ece8df] border-line';
            return (
              <div
                key={asset.file}
                className="paper-card flex flex-col overflow-hidden rounded-2xl p-2.5"
              >
                <div
                  className={`flex aspect-square items-center justify-center rounded-xl border ${tileBg}`}
                >
                  {asset.masked ? (
                    <span
                      className="mimore-mark-mask h-16 w-16 text-[#eb844b]"
                      role="img"
                      aria-label={asset.name}
                    />
                  ) : (
                    <img
                      src={asset.src}
                      alt={asset.name}
                      loading="lazy"
                      className={`h-16 w-16 object-contain ${
                        asset.file === 'ic_launcher_round.png'
                          ? 'rounded-full shadow-[0_6px_18px_rgba(25,24,21,0.14)] ring-1 ring-black/5'
                          : asset.file === 'ic_launcher.png'
                            ? 'rounded-2xl shadow-[0_6px_18px_rgba(25,24,21,0.12)] ring-1 ring-black/5'
                            : asset.file === 'mimore-logo.png'
                              ? 'rounded-2xl shadow-[0_8px_22px_rgba(0,0,0,0.4)]'
                              : 'rounded-2xl'
                      }`}
                    />
                  )}
                </div>
                <div className="mt-2.5 px-1 pb-0.5">
                  <div className="text-[12.5px] font-semibold leading-tight text-ink">
                    {asset.name}
                  </div>
                  <div className="mt-0.5 font-mono text-[10.5px] text-inkFaint">{asset.note}</div>
                </div>
              </div>
            );
          })}
        </div>

        {/* Typography & Palette strip */}
        <div className="mt-6 grid gap-4 lg:grid-cols-[1.15fr_0.85fr]">
          <div className="paper-card grid gap-4 rounded-2xl p-6 sm:grid-cols-3">
            <div>
              <p className="font-mono text-[10.5px] uppercase tracking-[0.12em] text-inkFaint">
                Display
              </p>
              <p className="mt-2 font-serif text-[28px] font-medium leading-none text-ink">
                Newsreader
              </p>
              <p className="mt-2 text-[12px] text-inkMuted">Titles &amp; wordmark</p>
            </div>
            <div>
              <p className="font-mono text-[10.5px] uppercase tracking-[0.12em] text-inkFaint">
                Interface
              </p>
              <p className="mt-2 text-[26px] font-semibold leading-none tracking-[-0.02em] text-ink">
                Figtree
              </p>
              <p className="mt-2 text-[12px] text-inkMuted">Controls &amp; body copy</p>
            </div>
            <div>
              <p className="font-mono text-[10.5px] uppercase tracking-[0.12em] text-inkFaint">
                Trace indices
              </p>
              <p className="mt-2 font-mono text-[20px] font-medium leading-none text-accent font-tnum">
                01 → 15
              </p>
              <p className="mt-2.5 text-[12px] text-inkMuted">IBM Plex Mono</p>
            </div>
          </div>

          <div className="paper-card flex overflow-hidden rounded-2xl p-2">
            {SWATCHES.map((s) => (
              <div
                key={s.hex}
                className="flex flex-1 flex-col justify-between rounded-xl p-2.5"
                style={{ backgroundColor: s.hex, color: s.text }}
              >
                <span className="font-mono text-[9.5px] font-medium opacity-80 font-tnum">
                  {s.hex}
                </span>
                <span className="mt-8 text-[10.5px] font-semibold leading-tight">{s.name}</span>
              </div>
            ))}
          </div>
        </div>
      </div>
    </section>
  );
}
