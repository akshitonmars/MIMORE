import { useEffect, useState } from 'react';
import { FALLBACK_RELEASE, VERSION_API_URL } from '../data/mimoreData';

export function useLatestRelease() {
  const [release, setRelease] = useState(FALLBACK_RELEASE);
  const [live, setLive] = useState(false);

  useEffect(() => {
    let active = true;
    const controller = new AbortController();

    async function fetchRelease() {
      try {
        const res = await fetch(VERSION_API_URL, {
          method: 'GET',
          signal: controller.signal,
          headers: { Accept: 'application/json' },
        });
        if (!res.ok) return;
        const data = await res.json();
        if (!active || !data || !data.latest_version_name || !data.apk_url) return;

        const tag = `v${data.latest_version_name}${
          data.latest_version_code ? `+${data.latest_version_code}` : ''
        }`;
        const matchesFallback =
          data.latest_version_name === FALLBACK_RELEASE.versionName &&
          Number(data.latest_version_code) === FALLBACK_RELEASE.versionCode;

        setRelease({
          ...FALLBACK_RELEASE,
          versionName: String(data.latest_version_name),
          versionCode: Number(data.latest_version_code) || FALLBACK_RELEASE.versionCode,
          apkUrl: String(data.apk_url),
          releaseUrl: `https://github.com/akshitonmars/MIMORE/releases/tag/${encodeURIComponent(tag)}`,
          sha256: matchesFallback ? FALLBACK_RELEASE.sha256 : '',
          releaseNotes: Array.isArray(data.release_notes) ? data.release_notes : [],
        });
        setLive(true);
      } catch {
        // Keep verified fallback metadata silently on CORS/network failure.
      }
    }

    fetchRelease();
    return () => {
      active = false;
      controller.abort();
    };
  }, []);

  return { release, live };
}
