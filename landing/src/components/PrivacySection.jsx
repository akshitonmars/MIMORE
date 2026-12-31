import { motion } from 'framer-motion';
import { EyeOff, Hand, ShieldCheck, SlidersHorizontal } from 'lucide-react';
import { PRIVACY_PILLARS } from '../data/mimoreData';

const ICONS = [ShieldCheck, EyeOff, Hand, SlidersHorizontal];

export default function PrivacySection() {
  return (
    <section id="privacy" className="scroll-mt-20 border-t border-line py-20 sm:py-24">
      <div className="mx-auto max-w-6xl px-4 sm:px-6">
        <div className="grid gap-10 lg:grid-cols-[0.85fr_1.15fr] lg:items-start lg:gap-14">
          <div className="lg:sticky lg:top-28">
            <p className="font-mono text-[11.5px] font-medium uppercase tracking-[0.14em] text-statusGreen">
              Safety &amp; privacy
            </p>
            <h2 className="mt-3 font-serif text-[clamp(2rem,4vw,3rem)] font-medium leading-[1.1] tracking-[-0.025em] text-ink">
              Locked away from what matters most.
            </h2>
            <p className="mt-4 text-[16px] leading-[1.6] text-inkMuted">
              An OS assistant only earns trust by knowing where to stop. Mimore enforces hard
              blocks, local redaction, and explicit user confirmations before sensitive actions.
            </p>
            <div className="paper-well mt-6 inline-flex items-center gap-2.5 rounded-2xl px-4 py-2.5 text-[13px] font-medium text-inkMuted">
              <span className="h-2 w-2 rounded-full bg-statusGreen" aria-hidden="true" />
              <span>Instant Kill Switch always accessible in the floating pill</span>
            </div>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            {PRIVACY_PILLARS.map((item, i) => {
              const Icon = ICONS[i] || ShieldCheck;
              return (
                <motion.article
                  key={item.code}
                  initial={{ opacity: 0, y: 16 }}
                  whileInView={{ opacity: 1, y: 0 }}
                  viewport={{ once: true, margin: '-50px' }}
                  transition={{ duration: 0.45, delay: i * 0.05, ease: [0.22, 1, 0.36, 1] }}
                  className="paper-card rounded-[24px] p-6"
                >
                  <div className="flex items-center justify-between">
                    <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-statusGreenSubtle text-statusGreen">
                      <Icon className="h-[18px] w-[18px]" />
                    </div>
                    <span className="font-mono text-[11px] font-medium text-inkFaint">
                      {item.code}
                    </span>
                  </div>
                  <h3 className="mt-4 text-[17px] font-semibold leading-[1.3] text-ink">
                    {item.title}
                  </h3>
                  <p className="mt-2 text-[14px] leading-[1.58] text-inkMuted">{item.body}</p>
                </motion.article>
              );
            })}
          </div>
        </div>
      </div>
    </section>
  );
}
