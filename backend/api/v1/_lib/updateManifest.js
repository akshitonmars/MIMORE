const PLAY_STORE_URL = 'https://play.google.com/store/apps/details?id=com.mimore.app';

function positiveInteger(value, fallback = null) {
  const parsed = Number.parseInt(String(value ?? ''), 10);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : fallback;
}

function booleanValue(value) {
  return ['1', 'true', 'yes', 'on'].includes(String(value ?? '').trim().toLowerCase());
}

function safeHttpsUrl(value) {
  try {
    const url = new URL(String(value ?? '').trim());
    return url.protocol === 'https:' ? url.toString() : null;
  } catch {
    return null;
  }
}

export function buildUpdateManifest({ env = process.env, query = {} } = {}) {
  const distribution = String(query.distribution ?? 'direct').trim().toLowerCase();
  if (!['direct', 'play'].includes(distribution)) {
    return { status: 400, body: { error: 'distribution must be direct or play' } };
  }

  const installedVersionCode = positiveInteger(query.versionCode, 0);
  if (!installedVersionCode) {
    return { status: 400, body: { error: 'A positive versionCode query parameter is required' } };
  }

  const latestVersionCode = positiveInteger(env.MIMORE_ANDROID_LATEST_VERSION_CODE);
  const minimumSupportedVersionCode = positiveInteger(
    env.MIMORE_ANDROID_MIN_SUPPORTED_VERSION_CODE,
    1,
  );
  if (!latestVersionCode) {
    return {
      status: 503,
      body: { error: 'Android update service is not configured' },
    };
  }
  if (minimumSupportedVersionCode > latestVersionCode) {
    return {
      status: 503,
      body: { error: 'Android update service has an invalid version configuration' },
    };
  }

  const updateAvailable = latestVersionCode > installedVersionCode;
  const forceUpdate = installedVersionCode < minimumSupportedVersionCode
    || (updateAvailable && booleanValue(env.MIMORE_ANDROID_FORCE_UPDATE));
  const apkUrl = safeHttpsUrl(env.MIMORE_ANDROID_APK_URL);
  const playStoreUrl = safeHttpsUrl(env.MIMORE_ANDROID_PLAY_STORE_URL) || PLAY_STORE_URL;
  const apkSha256 = String(env.MIMORE_ANDROID_APK_SHA256 ?? '').trim().toLowerCase();

  if (distribution === 'direct' && updateAvailable && !apkUrl) {
    return {
      status: 503,
      body: { error: 'Direct APK update is not ready yet' },
    };
  }

  if (distribution === 'direct' && updateAvailable && !/^[a-f0-9]{64}$/.test(apkSha256)) {
    return {
      status: 503,
      body: { error: 'Direct APK update is missing its SHA-256 checksum' },
    };
  }

  return {
    status: 200,
    body: {
      ok: true,
      platform: 'android',
      package_name: 'com.mimore.app',
      channel: String(env.MIMORE_ANDROID_RELEASE_CHANNEL || 'stable').trim().toLowerCase(),
      distribution,
      installed_version_code: installedVersionCode,
      latest_version_code: latestVersionCode,
      latest_version_name: String(env.MIMORE_ANDROID_LATEST_VERSION_NAME || '').trim(),
      minimum_supported_version_code: minimumSupportedVersionCode,
      update_available: updateAvailable,
      force_update: forceUpdate,
      release_notes: String(env.MIMORE_ANDROID_RELEASE_NOTES || '').trim(),
      download_url: distribution === 'direct' && updateAvailable ? apkUrl : null,
      download_sha256: distribution === 'direct' && updateAvailable && /^[a-f0-9]{64}$/.test(apkSha256)
        ? apkSha256
        : null,
      play_store_url: distribution === 'play' && updateAvailable ? playStoreUrl : null,
      checked_at: new Date().toISOString(),
    },
  };
}

const DEFAULT_GITHUB_REPO = 'akshitonmars/Mimore';
const VERSION_CACHE_TTL_MS = 60_000;
const GITHUB_FETCH_TIMEOUT_MS = 6500;

let cachedVersionPayload = null;
let cachedVersionRepo = '';
let cachedVersionAtMs = 0;

export function resetVersionCacheForTests() {
  cachedVersionPayload = null;
  cachedVersionRepo = '';
  cachedVersionAtMs = 0;
}

function emptyVersionPayload() {
  return {
    latest_version_code: 0,
    latest_version_name: '',
    min_supported_version_code: 0,
    force_update: false,
    apk_url: '',
    release_notes: [],
  };
}

export function parseReleaseNotes(body, maxLines = 5) {
  const raw = String(body || '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\r\n/g, '\n');
  const lines = raw.split('\n');
  const out = [];
  for (const line of lines) {
    if (out.length >= maxLines) break;
    const trimmed = line.trim();
    if (!trimmed) continue;
    if (trimmed.startsWith('#')) continue;
    if (/^\*\*full changelog\*\*:/i.test(trimmed)) continue;
    if (/^full changelog:/i.test(trimmed)) continue;
    if (/^\[optional\]$/i.test(trimmed)) continue;
    if (/^version\s*code\s*[:=]\s*\d+/i.test(trimmed)) continue;
    if (/^https?:\/\/\S+$/i.test(trimmed)) continue;

    // Strip leading bullet markers (-, *, •) and redundant [optional] tags.
    const cleaned = trimmed
      .replace(/^[-*•]\s+/, '')
      .replace(/\[optional\]/gi, '')
      .replace(/`/g, '')
      .replace(/\s+/g, ' ')
      .trim()
      .slice(0, 180);
    if (cleaned.length >= 3) {
      out.push(cleaned);
    }
  }
  return out;
}

export function parseGitHubReleasePayload(release) {
  if (!release || typeof release !== 'object') {
    return emptyVersionPayload();
  }

  const tagName = String(release.tag_name || '').trim();
  const body = String(release.body || '');

  // Strip leading "v" and any "+code" suffix: "v0.10.7+74" -> "0.10.7"
  const withoutV = tagName.replace(/^v/i, '');
  const plusIdx = withoutV.indexOf('+');
  const latestVersionName = (plusIdx >= 0 ? withoutV.slice(0, plusIdx) : withoutV).trim();

  // Extract version code after "+" in tag_name, fallback to `versionCode: <num>` in body, else 0.
  let latestVersionCode = 0;
  if (plusIdx >= 0) {
    const codePart = withoutV.slice(plusIdx + 1).trim();
    const match = codePart.match(/^(\d+)/);
    if (match) latestVersionCode = positiveInteger(match[1], 0);
  }
  if (!latestVersionCode) {
    const bodyMatch = body.match(/\bversionCode\s*[:=]\s*(\d+)/i);
    if (bodyMatch) latestVersionCode = positiveInteger(bodyMatch[1], 0);
  }

  const assets = Array.isArray(release.assets) ? release.assets : [];
  const apkAsset = assets.find((a) => {
    const name = String(a?.name || '').trim().toLowerCase();
    const url = safeHttpsUrl(a?.browser_download_url);
    return Boolean(url && (name.endsWith('.apk') || url.toLowerCase().split('?')[0].endsWith('.apk')));
  });
  const apkUrl = apkAsset ? safeHttpsUrl(apkAsset.browser_download_url) || '' : '';

  const isOptional = /\[optional\]/i.test(body);
  const forceUpdate = Boolean(apkUrl && latestVersionCode > 0 && !isOptional);

  return {
    latest_version_code: latestVersionCode,
    latest_version_name: latestVersionName,
    min_supported_version_code: forceUpdate ? latestVersionCode : 0,
    force_update: forceUpdate,
    apk_url: apkUrl,
    release_notes: parseReleaseNotes(body, 5),
  };
}

/**
 * Fetches latest GitHub Release for `GITHUB_REPO` (default `akshitonmars/Mimore`),
 * caching in memory for 60s to respect GitHub API rate limits while failing open.
 */
export async function fetchLatestAppVersion({
  env = process.env,
  fetchImpl = fetch,
  nowFn = () => Date.now(),
} = {}) {
  const repo = String(env.GITHUB_REPO || DEFAULT_GITHUB_REPO).trim() || DEFAULT_GITHUB_REPO;
  const nowMs = nowFn();

  if (
    cachedVersionPayload &&
    cachedVersionRepo === repo &&
    nowMs - cachedVersionAtMs < VERSION_CACHE_TTL_MS
  ) {
    return { status: 200, body: cachedVersionPayload };
  }

  const headers = {
    'User-Agent': 'Mimore-Backend',
    Accept: 'application/vnd.github+json',
  };
  const ghToken = String(env.GITHUB_TOKEN || '').trim();
  if (ghToken) {
    headers.Authorization = `Bearer ${ghToken}`;
  }

  try {
    const resp = await fetchImpl(`https://api.github.com/repos/${repo}/releases/latest`, {
      method: 'GET',
      headers,
      signal: AbortSignal.timeout(GITHUB_FETCH_TIMEOUT_MS),
    });
    if (!resp.ok) {
      console.warn(`[updateManifest] GitHub releases/latest HTTP ${resp.status} for ${repo}`);
      if (cachedVersionPayload && cachedVersionRepo === repo) {
        return { status: 200, body: cachedVersionPayload };
      }
      return { status: 200, body: emptyVersionPayload() };
    }
    const release = await resp.json();
    const parsed = parseGitHubReleasePayload(release);
    cachedVersionPayload = parsed;
    cachedVersionRepo = repo;
    cachedVersionAtMs = nowMs;
    return { status: 200, body: parsed };
  } catch (err) {
    console.warn('[updateManifest] GitHub releases/latest error:', err?.message || err);
    if (cachedVersionPayload && cachedVersionRepo === repo) {
      return { status: 200, body: cachedVersionPayload };
    }
    return { status: 200, body: emptyVersionPayload() };
  }
}
