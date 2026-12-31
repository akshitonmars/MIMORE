import { useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import { Check, ChevronRight } from 'lucide-react';
import { COMMAND_FLOWS, ECOSYSTEM_APPS } from '../data/mimoreData';

export default function EcosystemSection() {
  const [selectedId, setSelectedId] = useState(COMMAND_FLOWS[0].id);
  const activeFlow = COMMAND_FLOWS.find((f) => f.id === selectedId) || COMMAND_FLOWS[0];
  const marqueeItems = [...ECOSYSTEM_APPS, ...ECOSYSTEM_APPS];

  return (
    <section id="apps" className="scroll-mt-20 border-t border-line py-20 sm:py-24">
      <div className="mx-auto max-w-6xl px-4 sm:px-6">
        <div className="max-w-2xl">
          <p className="font-mono text-[11.5px] font-medium uppercase tracking-[0.14em] text-accent">
            Everyday apps
          </p>
          <h2 className="mt-3 font-serif text-[clamp(2rem,4vw,3rem)] font-medium leading-[1.1] tracking-[-0.025em] text-ink">
            Works inside the apps already on your phone.
          </h2>
          <p className="mt-4 text-[16px] leading-[1.6] text-inkMuted">
            No new integrations to connect. Mimore launches shortcuts and reads pruned on-screen
            controls directly across the apps you already use every day.
          </p>
        </div>
      </div>

      {/* Infinite marquee strip of real ecosystem logos */}
      <div className="relative mt-10 overflow-hidden py-2">
        <div className="pointer-events-none absolute inset-y-0 left-0 z-10 w-14 bg-gradient-to-r from-[var(--bg)] to-transparent sm:w-28" />
        <div className="pointer-events-none absolute inset-y-0 right-0 z-10 w-14 bg-gradient-to-l from-[var(--bg)] to-transparent sm:w-28" />
        <div className="marquee-track flex gap-3 px-3">
          {marqueeItems.map((app, i) => (
            <div
              key={`${app.name}-${i}`}
              className="paper-card flex shrink-0 items-center gap-3 rounded-2xl px-4 py-2.5"
            >
              <div className="flex h-8 w-8 shrink-0 items-center justify-center overflow-hidden rounded-lg bg-[#fffefa] p-0.5 ring-1 ring-black/5">
                <img
                  src={app.logo}
                  alt={app.name}
                  className="h-full w-full object-contain"
                  loading="lazy"
                />
              </div>
              <div className="pr-1">
                <div className="text-[13.5px] font-semibold leading-tight text-ink">
                  {app.name}
                </div>
                <div className="text-[11.5px] leading-tight text-inkFaint">{app.subtitle}</div>
              </div>
            </div>
          ))}
        </div>
      </div>

      {/* Interactive Pocket-Instrument Command Simulator */}
      <div className="mx-auto mt-14 max-w-6xl px-4 sm:px-6">
        <div className="paper-card overflow-hidden rounded-[28px] p-6 sm:p-8 lg:p-10">
          <div className="grid gap-8 lg:grid-cols-[0.88fr_1.12fr] lg:items-center lg:gap-12">
            <div>
              <p className="text-[12.5px] font-semibold uppercase tracking-[0.08em] text-inkFaint">
                Try a command preview
              </p>
              <h3 className="mt-2 font-serif text-[26px] font-medium leading-[1.2] tracking-[-0.02em] text-ink sm:text-[30px]">
                Ask once. Watch every step stay readable.
              </h3>
              <div className="mt-6 flex flex-col gap-2">
                {COMMAND_FLOWS.map((flow) => {
                  const selected = flow.id === selectedId;
                  return (
                    <button
                      key={flow.id}
                      type="button"
                      onClick={() => setSelectedId(flow.id)}
                      className={`group flex w-full items-center justify-between rounded-2xl border px-4 py-3 text-left transition-all ${
                        selected
                          ? 'border-[var(--accent)] bg-accentSubtle text-ink'
                          : 'border-line bg-well/60 text-inkMuted hover:bg-well hover:text-ink'
                      }`}
                    >
                      <div className="flex items-center gap-3">
                        <div className="flex -space-x-1.5">
                          {flow.apps.map((a) => (
                            <span
                              key={a.name}
                              className="flex h-7 w-7 items-center justify-center overflow-hidden rounded-lg bg-[#fffefa] p-0.5 ring-1 ring-black/10"
                            >
                              <img src={a.logo} alt="" className="h-full w-full object-contain" />
                            </span>
                          ))}
                        </div>
                        <div>
                          <div className="text-[14px] font-semibold text-ink">{flow.label}</div>
                          <div className="text-[12px] text-inkFaint">{flow.prompt}</div>
                        </div>
                      </div>
                      <ChevronRight
                        className={`h-4 w-4 shrink-0 transition-transform ${
                          selected ? 'translate-x-0.5 text-accent' : 'text-inkFaint'
                        }`}
                      />
                    </button>
                  );
                })}
              </div>
            </div>

            {/* Live step-trace card */}
            <div className="paper-well rounded-[24px] p-5 sm:p-6">
              <AnimatePresence mode="wait">
                <motion.div
                  key={activeFlow.id}
                  initial={{ opacity: 0, y: 10 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, y: -8 }}
                  transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
                >
                  {/* Floating pocket-instrument pill preview */}
                  <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line pb-4">
                    <div className="inline-flex items-center gap-2 rounded-full border border-line bg-surface px-3 py-1.5">
                      <span
                        className="mimore-mark-mask h-4 w-4 text-accent"
                        aria-hidden="true"
                      />
                      <span className="text-[12.5px] font-semibold text-ink">
                        {activeFlow.hudStatus}
                      </span>
                      <span className="flex h-4 w-4 items-center justify-center rounded-full bg-statusGreenSubtle text-statusGreen">
                        <Check className="h-2.5 w-2.5 stroke-[3]" />
                      </span>
                    </div>
                    <span className="font-mono text-[11px] font-medium text-inkFaint font-tnum">
                      04 STEPS · TRACE
                    </span>
                  </div>

                  {/* Prompt bubble */}
                  <div className="mt-4 rounded-2xl bg-accent px-4 py-3 text-[14.5px] font-medium text-onAccent">
                    &ldquo;{activeFlow.prompt}&rdquo;
                  </div>

                  {/* Step timeline with IBM Plex Mono indices */}
                  <ol className="mt-5 space-y-2.5">
                    {activeFlow.steps.map((s) => (
                      <li
                        key={s.idx}
                        className="flex items-start gap-3 rounded-xl border border-line bg-surface px-3.5 py-2.5"
                      >
                        <span className="mt-0.5 font-mono text-[11px] font-medium text-accent font-tnum">
                          {s.idx}
                        </span>
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <span className="text-[13px] font-semibold text-ink">{s.app}</span>
                            <span className="rounded-md bg-well px-2 py-0.5 font-mono text-[10.5px] text-inkFaint">
                              {s.tag}
                            </span>
                          </div>
                          <p className="mt-0.5 text-[12.5px] leading-[1.45] text-inkMuted">
                            {s.action}
                          </p>
                        </div>
                      </li>
                    ))}
                  </ol>

                  <p className="mt-4 text-[12.5px] leading-[1.5] text-inkMuted">
                    {activeFlow.resultSummary}
                  </p>
                </motion.div>
              </AnimatePresence>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
}
