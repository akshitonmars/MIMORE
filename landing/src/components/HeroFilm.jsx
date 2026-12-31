import { useEffect, useRef, useState } from 'react';
import { motion } from 'framer-motion';
import {
  ArrowDown,
  Download,
  Maximize2,
  Pause,
  Play,
  Volume2,
  VolumeX,
} from 'lucide-react';

function formatTime(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '0:00';
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${String(s).padStart(2, '0')}`;
}

export default function HeroFilm({ release, liveVersion }) {
  const videoRef = useRef(null);
  const filmWrapRef = useRef(null);
  const [playing, setPlaying] = useState(true);
  const [muted, setMuted] = useState(true);
  const [currentTime, setCurrentTime] = useState(0);
  const [duration, setDuration] = useState(82.5);

  useEffect(() => {
    const v = videoRef.current;
    if (!v) return;
    const onPlay = () => setPlaying(true);
    const onPause = () => setPlaying(false);
    const onTime = () => setCurrentTime(v.currentTime || 0);
    const onLoaded = () => {
      if (Number.isFinite(v.duration) && v.duration > 0) setDuration(v.duration);
    };
    v.addEventListener('play', onPlay);
    v.addEventListener('pause', onPause);
    v.addEventListener('timeupdate', onTime);
    v.addEventListener('loadedmetadata', onLoaded);
    return () => {
      v.removeEventListener('play', onPlay);
      v.removeEventListener('pause', onPause);
      v.removeEventListener('timeupdate', onTime);
      v.removeEventListener('loadedmetadata', onLoaded);
    };
  }, []);

  const togglePlay = () => {
    const v = videoRef.current;
    if (!v) return;
    if (v.paused) {
      v.play().catch(() => {});
    } else {
      v.pause();
    }
  };

  const toggleMute = () => {
    const v = videoRef.current;
    if (!v) return;
    const next = !v.muted;
    v.muted = next;
    setMuted(next);
    if (!next && v.paused) {
      v.play().catch(() => {});
    }
  };

  const watchWithSound = () => {
    const v = videoRef.current;
    filmWrapRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    if (!v) return;
    v.currentTime = 0;
    v.muted = false;
    setMuted(false);
    v.play().catch(() => {});
  };

  const handleScrub = (e) => {
    const v = videoRef.current;
    if (!v || !duration) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const ratio = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
    v.currentTime = ratio * duration;
    setCurrentTime(v.currentTime);
  };

  const handleFullscreen = () => {
    const v = videoRef.current;
    if (!v) return;
    if (v.requestFullscreen) {
      v.requestFullscreen().catch(() => {});
    } else if (v.webkitEnterFullscreen) {
      v.webkitEnterFullscreen();
    }
  };

  const progress = duration > 0 ? Math.min(100, (currentTime / duration) * 100) : 0;

  return (
    <section
      id="top"
      className="relative px-4 pb-16 pt-28 sm:px-6 sm:pb-24 sm:pt-32 lg:pt-36"
    >
      <div className="mx-auto grid max-w-6xl items-center gap-12 lg:grid-cols-[1.08fr_0.92fr] lg:gap-16">
        {/* Left — Editorial copy */}
        <motion.div
          initial={{ opacity: 0, y: 18 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.55, ease: [0.22, 1, 0.36, 1] }}
        >
          <a
            href="#download"
            className="inline-flex items-center gap-2 rounded-full border border-line bg-surface px-3.5 py-1.5 text-[12.5px] font-medium text-inkMuted transition-colors hover:border-accent/40 hover:text-ink"
          >
            <span
              className="h-2 w-2 rounded-full bg-statusGreen"
              aria-hidden="true"
            />
            <span>Native Android OS Agent</span>
            <span className="text-inkFaint">·</span>
            <span className="font-mono text-[11.5px] font-medium text-ink font-tnum">
              v{release.versionName}
            </span>
            {liveVersion && (
              <span className="rounded-full bg-statusGreenSubtle px-1.5 py-0.5 text-[10.5px] font-semibold text-statusGreen">
                Live
              </span>
            )}
          </a>

          <h1 className="mt-6 font-serif text-[clamp(2.85rem,6vw,4.85rem)] font-medium leading-[1.03] tracking-[-0.03em] text-ink">
            Your phone,
            <br />
            <span className="text-accent">handled quietly.</span>
          </h1>

          <p className="mt-6 max-w-xl text-[17px] leading-[1.6] text-inkMuted sm:text-[18.5px]">
            Mimore is a calm, native Android assistant that sees what&rsquo;s on your screen,
            navigates everyday apps for you, and pauses before anything sensitive.
          </p>

          <div className="mt-9 flex flex-wrap items-center gap-3">
            <a
              href={release.apkUrl}
              className="inline-flex items-center gap-2.5 rounded-2xl bg-accent px-6 py-3.5 text-[15px] font-semibold text-onAccent shadow-[0_8px_24px_-10px_rgba(200,85,30,0.55)] transition-all hover:opacity-95 active:scale-[0.985]"
            >
              <Download className="h-4 w-4" />
              <span>Download APK</span>
              <span className="font-mono text-[12px] font-medium opacity-85 font-tnum">
                v{release.versionName}
              </span>
            </a>

            <button
              type="button"
              onClick={watchWithSound}
              className="inline-flex items-center gap-2 rounded-2xl border border-line bg-surface px-5 py-3.5 text-[15px] font-semibold text-ink transition-colors hover:bg-well active:scale-[0.985]"
            >
              <Volume2 className="h-4 w-4 text-accent" />
              <span>Watch launch film</span>
            </button>
          </div>

          <dl className="mt-10 grid max-w-lg grid-cols-2 gap-x-6 gap-y-4 border-t border-line pt-6 sm:grid-cols-4">
            <div>
              <dt className="text-[11.5px] font-medium text-inkFaint">Platform</dt>
              <dd className="mt-0.5 text-[13.5px] font-semibold text-ink">Android 11+</dd>
            </div>
            <div>
              <dt className="text-[11.5px] font-medium text-inkFaint">Built with</dt>
              <dd className="mt-0.5 text-[13.5px] font-semibold text-ink">Kotlin · Compose</dd>
            </div>
            <div>
              <dt className="text-[11.5px] font-medium text-inkFaint">Build</dt>
              <dd className="mt-0.5 font-mono text-[13px] font-medium text-ink font-tnum">
                {release.versionCode} · {release.apkSizeLabel}
              </dd>
            </div>
            <div>
              <dt className="text-[11.5px] font-medium text-inkFaint">Checksum</dt>
              <dd className="mt-0.5 text-[13.5px] font-semibold text-statusGreen">SHA-256</dd>
            </div>
          </dl>

          <a
            href="#apps"
            className="mt-8 hidden items-center gap-1.5 text-[13px] font-medium text-inkFaint transition-colors hover:text-ink lg:inline-flex"
          >
            <ArrowDown className="h-3.5 w-3.5" />
            <span>Explore supported apps &amp; controls</span>
          </a>
        </motion.div>

        {/* Right — Launch Promo Film (1080×1350, 4:5 portrait) */}
        <motion.div
          id="film"
          ref={filmWrapRef}
          initial={{ opacity: 0, y: 24, scale: 0.98 }}
          animate={{ opacity: 1, y: 0, scale: 1 }}
          transition={{ duration: 0.65, delay: 0.08, ease: [0.22, 1, 0.36, 1] }}
          className="relative mx-auto w-full max-w-[430px] scroll-mt-24 lg:ml-auto lg:mr-0"
        >
          <div className="film-frame relative overflow-hidden rounded-[28px] border border-line bg-[#f7f4ee]">
            <div className="relative aspect-[4/5] w-full overflow-hidden">
              <video
                ref={videoRef}
                src="/media/mimore-launch-video.mp4"
                poster="/media/mimore-video-poster.jpg"
                autoPlay
                muted
                loop
                playsInline
                preload="metadata"
                onClick={togglePlay}
                className="h-full w-full cursor-pointer object-cover"
                aria-label="Mimore official launch film"
              />

              {/* Subtle bottom control scrim */}
              <div className="pointer-events-none absolute inset-x-0 bottom-0 h-28 bg-gradient-to-t from-[#191815]/40 via-[#191815]/10 to-transparent" />

              {/* Top floating label matching Mimore's pocket-instrument pill */}
              <div className="pointer-events-none absolute left-4 top-4 inline-flex items-center gap-2 rounded-full border border-[#191815]/10 bg-[#fffefa]/90 px-3 py-1.5 shadow-sm backdrop-blur-md">
                <img
                  src="/assets/ic_launcher_round.png"
                  alt=""
                  className="h-4 w-4 rounded-full"
                />
                <span className="text-[11.5px] font-semibold text-[#191815]">
                  Launch Film
                </span>
                <span className="font-mono text-[10.5px] text-[#5d5a52] font-tnum">
                  1:22
                </span>
              </div>

              {/* Minimal controls bar */}
              <div className="absolute inset-x-3 bottom-3 rounded-2xl border border-white/15 bg-[#191815]/80 px-3 py-2.5 text-[#f2efe9] shadow-lg backdrop-blur-md">
                <div
                  role="slider"
                  tabIndex={0}
                  aria-label="Seek launch film"
                  aria-valuemin={0}
                  aria-valuemax={Math.round(duration)}
                  aria-valuenow={Math.round(currentTime)}
                  onClick={handleScrub}
                  className="mb-2 h-1.5 w-full cursor-pointer overflow-hidden rounded-full bg-white/20"
                >
                  <div
                    className="h-full rounded-full bg-[#eb844b] transition-[width] duration-150"
                    style={{ width: `${progress}%` }}
                  />
                </div>
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={togglePlay}
                      className="flex h-7 w-7 items-center justify-center rounded-lg bg-white/15 transition-colors hover:bg-white/25"
                      aria-label={playing ? 'Pause film' : 'Play film'}
                    >
                      {playing ? (
                        <Pause className="h-3.5 w-3.5" />
                      ) : (
                        <Play className="h-3.5 w-3.5 translate-x-[0.5px]" />
                      )}
                    </button>
                    <button
                      type="button"
                      onClick={toggleMute}
                      className="flex h-7 w-7 items-center justify-center rounded-lg bg-white/15 transition-colors hover:bg-white/25"
                      aria-label={muted ? 'Unmute film' : 'Mute film'}
                    >
                      {muted ? (
                        <VolumeX className="h-3.5 w-3.5" />
                      ) : (
                        <Volume2 className="h-3.5 w-3.5 text-[#eb844b]" />
                      )}
                    </button>
                    <span className="font-mono text-[11px] text-[#f2efe9]/90 font-tnum">
                      {formatTime(currentTime)} / {formatTime(duration)}
                    </span>
                  </div>
                  <button
                    type="button"
                    onClick={handleFullscreen}
                    className="flex h-7 w-7 items-center justify-center rounded-lg bg-white/15 transition-colors hover:bg-white/25"
                    aria-label="Open fullscreen film"
                  >
                    <Maximize2 className="h-3.5 w-3.5" />
                  </button>
                </div>
              </div>
            </div>
          </div>

          <p className="mt-3 text-center text-[12px] text-inkFaint">
            {muted ? 'Playing muted — tap speaker or “Watch launch film” for audio.' : 'Audio on · 1080×1350 studio film'}
          </p>
        </motion.div>
      </div>
    </section>
  );
}
