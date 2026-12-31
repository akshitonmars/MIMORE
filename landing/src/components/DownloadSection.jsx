import { useState } from 'react';
import {
  Check,
  ChevronDown,
  Copy,
  Download,
  ExternalLink,
  ShieldAlert,
  Terminal,
} from 'lucide-react';
import { GITHUB_RELEASES_URL } from '../data/mimoreData';

export default function DownloadSection({ release, liveVersion }) {
  const [copiedSha, setCopiedSha] = useState(false);
  const [copiedAdb, setCopiedAdb] = useState(false);
  const [showPlayProtect, setShowPlayProtect] = useState(true);

  const apkFilename = `Mimore-v${release.versionName}-release.apk`;
  const adbCommand = `adb install -r ${apkFilename}`;

  const copyText = (text, setFlag) => {
    if (!navigator.clipboard) return;
    navigator.clipboard
      .writeText(text)
      .then(() => {
        setFlag(true);
        setTimeout(() => setFlag(false), 1800);
      })
      .catch(() => {});
  };

  return (
    <section id="download" className="scroll-mt-20 border-t border-line py-20 sm:py-28">
      <div className="mx-auto max-w-6xl px-4 sm:px-6">
        <div className="paper-card overflow-hidden rounded-[32px] p-6 sm:p-10 lg:p-12">
          <div className="grid gap-10 lg:grid-cols-[1.05fr_0.95fr] lg:items-start lg:gap-14">
            {/* Left — Release CTA */}
            <div>
              <div className="flex items-center gap-3">
                <img
                  src="/assets/ic_launcher_round.png"
                  alt="Mimore app icon"
                  className="h-12 w-12 rounded-2xl shadow-sm"
                />
                <div>
                  <p className="font-mono text-[11.5px] font-medium uppercase tracking-[0.12em] text-accent">
                    Direct APK release
                  </p>
                  <div className="mt-0.5 flex items-center gap-2">
                    <span className="font-serif text-[26px] font-medium leading-none text-ink">
                      Mimore v{release.versionName}
                    </span>
                    <span className="rounded-md bg-well px-2 py-0.5 font-mono text-[11px] font-medium text-inkMuted font-tnum">
                      build {release.versionCode}
                    </span>
                  </div>
                </div>
              </div>

              <p className="mt-6 max-w-lg text-[15.5px] leading-[1.6] text-inkMuted">
                Signed release APK hosted on GitHub Releases with built-in over-the-air update
                checks. Requires Android 11 or newer.
              </p>

              <div className="mt-7 flex flex-wrap items-center gap-3">
                <a
                  href={release.apkUrl}
                  className="inline-flex items-center gap-2.5 rounded-2xl bg-accent px-6 py-3.5 text-[15px] font-semibold text-onAccent shadow-[0_8px_24px_-10px_rgba(200,85,30,0.55)] transition-all hover:opacity-95 active:scale-[0.985]"
                >
                  <Download className="h-4 w-4" />
                  <span>Download {apkFilename}</span>
                </a>

                <a
                  href={release.releaseUrl || GITHUB_RELEASES_URL}
                  target="_blank"
                  rel="noreferrer"
                  className="inline-flex items-center gap-2 rounded-2xl border border-line bg-well/70 px-5 py-3.5 text-[14.5px] font-semibold text-ink transition-colors hover:bg-well"
                >
                  <span>GitHub Releases</span>
                  <ExternalLink className="h-3.5 w-3.5 text-inkMuted" />
                </a>
              </div>

              {/* Technical verification strip */}
              <div className="mt-8 space-y-3 border-t border-line pt-6">
                <div className="flex flex-wrap items-center justify-between gap-2 text-[12.5px] text-inkMuted">
                  <span>
                    Package:{' '}
                    <code className="font-mono text-[12px] text-ink">{release.packageName}</code>
                  </span>
                  <span>
                    Source:{' '}
                    <span className="font-medium text-statusGreen">
                      {liveVersion ? 'Live from /app/version' : 'Verified release metadata'}
                    </span>
                  </span>
                </div>

                {release.sha256 && (
                  <div className="paper-well flex items-center justify-between gap-3 rounded-xl px-3.5 py-2.5">
                    <div className="min-w-0">
                      <div className="text-[10.5px] font-semibold uppercase tracking-[0.08em] text-inkFaint">
                        APK SHA-256
                      </div>
                      <code className="block truncate font-mono text-[11.5px] text-ink font-tnum">
                        {release.sha256}
                      </code>
                    </div>
                    <button
                      type="button"
                      onClick={() => copyText(release.sha256, setCopiedSha)}
                      className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-line bg-surface text-inkMuted transition-colors hover:text-ink"
                      aria-label="Copy APK SHA-256 checksum"
                    >
                      {copiedSha ? (
                        <Check className="h-3.5 w-3.5 text-statusGreen" />
                      ) : (
                        <Copy className="h-3.5 w-3.5" />
                      )}
                    </button>
                  </div>
                )}
              </div>
            </div>

            {/* Right — Honest install notes & Play Protect guidance */}
            <div className="space-y-3">
              <div className="paper-well rounded-[22px] p-5">
                <h3 className="text-[14px] font-semibold text-ink">Quick setup (3 steps)</h3>
                <ol className="mt-3.5 space-y-3 text-[13.5px] leading-[1.5] text-inkMuted">
                  <li className="flex items-start gap-3">
                    <span className="mt-0.5 font-mono text-[11px] font-medium text-accent font-tnum">
                      01
                    </span>
                    <span>Download and install the signed release APK on your Android phone.</span>
                  </li>
                  <li className="flex items-start gap-3">
                    <span className="mt-0.5 font-mono text-[11px] font-medium text-accent font-tnum">
                      02
                    </span>
                    <span>Sign in and confirm your email — Mimore opens right back into the app.</span>
                  </li>
                  <li className="flex items-start gap-3">
                    <span className="mt-0.5 font-mono text-[11px] font-medium text-accent font-tnum">
                      03
                    </span>
                    <span>
                      Enable Accessibility and optional Overlay / VIP Watch permissions inside
                      onboarding. Financial apps stay hard-blocked by default.
                    </span>
                  </li>
                </ol>
              </div>

              <div className="paper-well overflow-hidden rounded-[22px]">
                <button
                  type="button"
                  onClick={() => setShowPlayProtect((v) => !v)}
                  className="flex w-full items-center justify-between gap-3 px-5 py-4 text-left"
                  aria-expanded={showPlayProtect}
                >
                  <span className="flex items-center gap-2.5 text-[13.5px] font-semibold text-ink">
                    <ShieldAlert className="h-4 w-4 text-statusWarn" />
                    <span>Why Play Protect may block sideload installs</span>
                  </span>
                  <ChevronDown
                    className={`h-4 w-4 shrink-0 text-inkFaint transition-transform duration-200 ${
                      showPlayProtect ? 'rotate-180' : ''
                    }`}
                  />
                </button>
                {showPlayProtect && (
                  <div className="border-t border-line px-5 pb-5 pt-3.5 text-[13px] leading-[1.55] text-inkMuted">
                    <p>
                      In regions with Play Protect Enhanced Fraud Protection (including India),
                      Android automatically blocks internet-sideloaded APKs that declare{' '}
                      <code className="font-mono text-[11.5px] text-ink">
                        BIND_ACCESSIBILITY_SERVICE
                      </code>{' '}
                      or{' '}
                      <code className="font-mono text-[11.5px] text-ink">
                        BIND_NOTIFICATION_LISTENER_SERVICE
                      </code>
                      . Verify the SHA-256 above, or install cleanly over ADB without pausing Play
                      Protect:
                    </p>
                    <div className="mt-3 flex items-center justify-between gap-2 rounded-xl border border-line bg-surface px-3 py-2">
                      <span className="flex min-w-0 items-center gap-2">
                        <Terminal className="h-3.5 w-3.5 shrink-0 text-accent" />
                        <code className="truncate font-mono text-[11.5px] text-ink">
                          {adbCommand}
                        </code>
                      </span>
                      <button
                        type="button"
                        onClick={() => copyText(adbCommand, setCopiedAdb)}
                        className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-line bg-well/70 text-inkMuted hover:text-ink"
                        aria-label="Copy adb install command"
                      >
                        {copiedAdb ? (
                          <Check className="h-3.5 w-3.5 text-statusGreen" />
                        ) : (
                          <Copy className="h-3.5 w-3.5" />
                        )}
                      </button>
                    </div>
                  </div>
                )}
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
}
