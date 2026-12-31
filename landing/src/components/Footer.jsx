import { GITHUB_RELEASES_URL, GITHUB_REPO_URL } from '../data/mimoreData';

export default function Footer({ release }) {
  return (
    <footer className="border-t border-line py-10">
      <div className="mx-auto flex max-w-6xl flex-col items-start justify-between gap-6 px-4 sm:flex-row sm:items-center sm:px-6">
        <div className="flex items-center gap-3">
          <span className="mimore-mark-mask h-5 w-5 text-accent" aria-hidden="true" />
          <span className="font-serif text-[19px] font-medium leading-none text-ink">
            Mimore
          </span>
          <span className="text-inkFaint">·</span>
          <span className="text-[12.5px] text-inkFaint">
            Native Android OS Agent · v{release.versionName}
          </span>
        </div>

        <nav className="flex flex-wrap items-center gap-x-5 gap-y-2 text-[13px] font-medium text-inkMuted">
          <a href="#film" className="transition-colors hover:text-ink">
            Film
          </a>
          <a href="#apps" className="transition-colors hover:text-ink">
            Apps
          </a>
          <a href="#privacy" className="transition-colors hover:text-ink">
            Privacy
          </a>
          <a href="#plans" className="transition-colors hover:text-ink">
            Plans
          </a>
          <a
            href={GITHUB_RELEASES_URL}
            target="_blank"
            rel="noreferrer"
            className="transition-colors hover:text-ink"
          >
            Releases
          </a>
          <a
            href={GITHUB_REPO_URL}
            target="_blank"
            rel="noreferrer"
            className="transition-colors hover:text-ink"
          >
            GitHub
          </a>
        </nav>
      </div>
    </footer>
  );
}
