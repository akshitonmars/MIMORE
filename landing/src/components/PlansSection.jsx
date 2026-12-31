import { ArrowRight, History, Mic, MessageSquareReply, Zap } from 'lucide-react';
import { PRO_COMPARISON_METRICS, PRO_FEATURES } from '../data/mimoreData';

const FEATURE_ICONS = [Zap, MessageSquareReply, Mic, History];

export default function PlansSection() {
  return (
    <section id="plans" className="scroll-mt-20 border-t border-line py-20 sm:py-24">
      <div className="mx-auto max-w-6xl px-4 sm:px-6">
        <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-end">
          <div className="max-w-xl">
            <p className="font-mono text-[11.5px] font-medium uppercase tracking-[0.14em] text-accent">
              Free &amp; Pro
            </p>
            <h2 className="mt-3 font-serif text-[clamp(2rem,4vw,3rem)] font-medium leading-[1.1] tracking-[-0.025em] text-ink">
              Start free. Reserve Pro inside the app.
            </h2>
          </div>
          <div className="flex flex-wrap gap-2 text-[12px] font-medium text-inkMuted">
            <span className="rounded-full border border-line bg-surface px-3 py-1">
              Waitlist open
            </span>
            <span className="rounded-full border border-line bg-surface px-3 py-1">
              No card needed
            </span>
            <span className="rounded-full border border-line bg-surface px-3 py-1">
              Cancel anytime
            </span>
          </div>
        </div>

        <div className="mt-10 grid gap-5 lg:grid-cols-[1.08fr_0.92fr]">
          {/* Exact Free vs Pro proportional split bar card matching ProWaitlistScreen.kt */}
          <div className="paper-card rounded-[28px] p-6 sm:p-8">
            <div className="flex items-center justify-between border-b border-line pb-4">
              <span className="text-[14px] font-semibold text-ink">Plan limits</span>
              <div className="flex items-center gap-4 text-[12.5px] font-semibold">
                <span className="inline-flex items-center gap-1.5 text-inkMuted">
                  <span className="h-2.5 w-2.5 rounded-full bg-inkFaint/40" />
                  Free
                </span>
                <span className="inline-flex items-center gap-1.5 text-statusGreen">
                  <span className="h-2.5 w-2.5 rounded-full bg-statusGreen" />
                  Pro
                </span>
              </div>
            </div>

            <div className="mt-6 space-y-6">
              {PRO_COMPARISON_METRICS.map((m) => {
                const freePct = Math.max(8, Math.round((m.freeValue / m.proValue) * 100));
                return (
                  <div key={m.label}>
                    <div className="flex items-baseline justify-between gap-2 text-[13.5px]">
                      <span className="font-medium text-ink">{m.label}</span>
                      <span className="font-mono text-[12.5px] font-tnum">
                        <span className="text-inkMuted">{m.freeText}</span>
                        <span className="mx-2 text-inkFaint">→</span>
                        <span className="font-semibold text-statusGreen">{m.proText}</span>
                      </span>
                    </div>
                    <div className="mt-2.5 flex h-2 w-full overflow-hidden rounded-full bg-well">
                      <div
                        className="h-full rounded-l-full bg-inkFaint/40"
                        style={{ width: `${freePct}%` }}
                      />
                      <div
                        className="h-full rounded-r-full bg-statusGreen"
                        style={{ width: `${100 - freePct}%` }}
                      />
                    </div>
                  </div>
                );
              })}
            </div>

            <div className="mt-8 flex flex-wrap items-center justify-between gap-3 border-t border-line pt-5">
              <p className="text-[13px] text-inkMuted">
                Join the Pro waitlist from <strong className="font-semibold text-ink">Settings → Mimore Pro</strong> inside the app.
              </p>
              <a
                href="#download"
                className="inline-flex items-center gap-1.5 text-[13.5px] font-semibold text-accent transition-opacity hover:opacity-80"
              >
                <span>Get the app</span>
                <ArrowRight className="h-3.5 w-3.5" />
              </a>
            </div>
          </div>

          {/* Pro feature quartet */}
          <div className="grid gap-3.5 sm:grid-cols-2 lg:grid-cols-1">
            {PRO_FEATURES.map((feat, i) => {
              const Icon = FEATURE_ICONS[i] || Zap;
              return (
                <div
                  key={feat.title}
                  className="paper-card flex items-start gap-4 rounded-[22px] p-5"
                >
                  <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-accentSubtle text-accent">
                    <Icon className="h-[18px] w-[18px]" />
                  </div>
                  <div>
                    <h3 className="text-[15.5px] font-semibold text-ink">{feat.title}</h3>
                    <p className="mt-1 text-[13.5px] leading-[1.5] text-inkMuted">
                      {feat.subtitle}
                    </p>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      </div>
    </section>
  );
}
