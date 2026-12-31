import { motion } from 'framer-motion';
import { ARCHITECTURE_STAGES } from '../data/mimoreData';

const FILM_STILLS = [
  {
    src: '/media/mimore-scene-apps.jpg',
    caption: 'App navigation',
    sub: 'Opens Blinkit, Zepto, WhatsApp, YouTube & Maps.',
  },
  {
    src: '/media/mimore-scene-weather.jpg',
    caption: 'VIP Watch & replies',
    sub: 'Highlights important messages and drafts smart replies for you.',
  },
  {
    src: '/media/mimore-scene-loop.jpg',
    caption: 'Always in the loop',
    sub: 'Calm floating feedback without jarring overlays.',
  },
];

export default function HowItWorksSection() {
  return (
    <section id="how" className="scroll-mt-20 border-t border-line py-20 sm:py-24">
      <div className="mx-auto max-w-6xl px-4 sm:px-6">
        <div className="max-w-2xl">
          <p className="font-mono text-[11.5px] font-medium uppercase tracking-[0.14em] text-accent">
            Architecture
          </p>
          <h2 className="mt-3 font-serif text-[clamp(2rem,4vw,3rem)] font-medium leading-[1.1] tracking-[-0.025em] text-ink">
            Fast shortcuts when possible. Quiet reasoning when needed.
          </h2>
        </div>

        {/* 3 architectural stages */}
        <div className="mt-12 grid gap-4 md:grid-cols-3">
          {ARCHITECTURE_STAGES.map((stage, i) => (
            <motion.article
              key={stage.idx}
              initial={{ opacity: 0, y: 16 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, margin: '-60px' }}
              transition={{ duration: 0.45, delay: i * 0.06, ease: [0.22, 1, 0.36, 1] }}
              className="paper-card flex flex-col justify-between rounded-[24px] p-6"
            >
              <div>
                <span className="font-mono text-[12px] font-medium text-accent font-tnum">
                  {stage.idx}
                </span>
                <h3 className="mt-3 text-[19px] font-semibold tracking-[-0.015em] text-ink">
                  {stage.title}
                </h3>
                <p className="mt-2.5 text-[14.5px] leading-[1.6] text-inkMuted">
                  {stage.description}
                </p>
              </div>
              <p className="mt-6 border-t border-line pt-4 font-mono text-[11px] text-inkFaint">
                {stage.detail}
              </p>
            </motion.article>
          ))}
        </div>

        {/* Real frames captured from the launch film */}
        <div className="mt-14 grid gap-5 sm:grid-cols-3">
          {FILM_STILLS.map((still, i) => (
            <motion.figure
              key={still.src}
              initial={{ opacity: 0, y: 18 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, margin: '-50px' }}
              transition={{ duration: 0.5, delay: i * 0.07, ease: [0.22, 1, 0.36, 1] }}
              className="group"
            >
              <div className="paper-card overflow-hidden rounded-[22px] bg-[#f7f4ee]">
                <img
                  src={still.src}
                  alt={still.caption}
                  loading="lazy"
                  className="aspect-[4/5] w-full object-cover transition-transform duration-500 group-hover:scale-[1.02]"
                />
              </div>
              <figcaption className="mt-3 px-1">
                <div className="text-[14px] font-semibold text-ink">{still.caption}</div>
                <div className="mt-0.5 text-[13px] text-inkMuted">{still.sub}</div>
              </figcaption>
            </motion.figure>
          ))}
        </div>
      </div>
    </section>
  );
}
