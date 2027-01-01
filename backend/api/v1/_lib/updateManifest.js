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
const HUMANIZE_TIMEOUT_MS = 7000;

export const DEFAULT_WHATS_NEW_FALLBACK = [
  'Faster performance and smoother experience across the app',
  'Bug fixes and stability improvements',
];

const JARGON_FORBIDDEN_RE = /\b(api|webrtc|sse|http\s*\d{0,3}|json|viewmodel|compose|room\s*db|sqlite|cdp|keystore|groq|steel(?:\.dev)?|gemini|flash[- ]?lite|pr\s*#?\d+|pull\s*request|commit|refactor(?:ed|ing)?|merge(?:d)?|endpoint|webhook|middleware|coroutine|kotlin|javascript|typescript|vercel|gradle|apk|sha[- ]?256|jwt|oauth|neon|postgres|backend|frontend|sdk|regex|stack\s*trace)\b|\b[a-f0-9]{7,40}\b|\b[\w-]+\.(?:kt|js|mjs|ts|tsx|json|sql|xml|yml|yaml|gradle)\b/i;

let cachedVersionPayload = null;
let cachedVersionRepo = '';
let cachedVersionAtMs = 0;
const humanizedNotesCache = new Map();

export function resetVersionCacheForTests() {
  cachedVersionPayload = null;
  cachedVersionRepo = '';
  cachedVersionAtMs = 0;
  humanizedNotesCache.clear();
}

function emptyVersionPayload() {
  return {
    latest_version_code: 0,
    latest_version_name: '',
    min_supported_version_code: 0,
    force_update: false,
    apk_url: '',
    whats_new: [...DEFAULT_WHATS_NEW_FALLBACK],
    release_notes: [...DEFAULT_WHATS_NEW_FALLBACK],
  };
}

export function extractExplicitUserNotes(body, maxLines = 5) {
  const raw = String(body || '').replace(/\r\n/g, '\n');
  if (!raw.trim()) return [];

  // 1. Explicit HTML comment block: <!-- user-notes --> ... <!-- /user-notes --> (or end of body)
  const markerMatch = raw.match(/<!--\s*user-notes\s*-->([\s\S]*?)(?:<!--\s*\/user-notes\s*-->|$)/i);
  if (markerMatch) {
    const parsed = parseReleaseNotes(markerMatch[1], maxLines);
    if (parsed.length > 0) return parsed;
  }

  // 2. Explicit "## What's New" markdown heading section
  const headingMatch = raw.match(/(?:^|\n)#{1,4}\s*what['’]s\s+new\s*\n([\s\S]*?)(?=\n#{1,4}\s+|\n\*\*full changelog\*\*|$)/i);
  if (headingMatch) {
    const parsed = parseReleaseNotes(headingMatch[1], maxLines);
    if (parsed.length > 0) return parsed;
  }

  return [];
}

function sanitizeHumanBullet(raw) {
  return String(raw || '')
    .replace(/^[-*•\d.)]+\s+/, '')
    .replace(/^["'`]+|["'`]+$/g, '')
    .replace(/\*\*|__|`/g, '')
    .replace(/\[[^\]]+\]\([^)]+\)/g, '')
    .replace(/\s+/g, ' ')
    .replace(/[.;:\s]+$/, '')
    .trim();
}

export function isCleanHumanBullet(bullet) {
  const cleaned = sanitizeHumanBullet(bullet);
  if (cleaned.length < 8 || cleaned.length > 110) return false;
  if (JARGON_FORBIDDEN_RE.test(cleaned)) return false;
  if (/^https?:\/\//i.test(cleaned)) return false;
  const wordCount = cleaned.split(/\s+/).length;
  return wordCount >= 3 && wordCount <= 18;
}

const HUMANIZE_SYSTEM_PROMPT = `You rewrite software release notes into friendly, plain-English "What's new" bullets for everyday mobile app users (friends who are NOT developers).

STRICT RULES:
- Output ONLY a JSON object: {"bullets": ["...", "...", "..."]}
- Write 3 to 5 short, crystal-clear bullet points (max 10 to 14 words each).
- Summarize ONLY real, concrete changes actually mentioned in RAW_NOTES. NEVER invent generic filler like "App launches faster", "Subtle performance boosts", or "Minor visual tweaks" unless RAW_NOTES specifically mentions them.
- Write as if telling a friend what just got better in the app they use every day.
- STRICTLY FORBID all technical jargon: never mention API, WebRTC, SSE, HTTP, JSON, ViewModel, Compose, Room DB, CDP, keystore, Groq, Steel, Gemini, PR #, commit hashes, filenames, code names, endpoints, or developer terms.
- Focus purely on what the user can see, feel, or do better now.
- Good examples:
  - "Watch Desk scroll and click through websites live instead of static pictures"
  - "Take control of Desk's browser anytime to sign in or tap pages yourself"
  - "Camera and selfie commands are faster and way more reliable"
  - "Smoother animations and cleaner sidebar layout"`;

function parseBulletsFromLlmJson(text) {
  if (!text) return [];
  const raw = String(text).trim();
  const start = raw.indexOf('{');
  const end = raw.lastIndexOf('}');
  if (start >= 0 && end > start) {
    try {
      const obj = JSON.parse(raw.slice(start, end + 1));
      const arr = Array.isArray(obj?.bullets) ? obj.bullets : (Array.isArray(obj?.whats_new) ? obj.whats_new : []);
      return arr.map(sanitizeHumanBullet).filter(isCleanHumanBullet).slice(0, 5);
    } catch {
      // fall through
    }
  }
  return raw
    .split('\n')
    .map(sanitizeHumanBullet)
    .filter(isCleanHumanBullet)
    .slice(0, 5);
}

/**
 * Rewrites raw GitHub release notes into plain-English user-facing bullets.
 * Cached per release `tagName` so the LLM call executes at most once per release.
 */
export async function humanizeReleaseNotes(
  body,
  { tagName = '', env = process.env, fetchImpl = fetch } = {},
) {
  const cleanTag = String(tagName || '').trim();
  if (cleanTag && humanizedNotesCache.has(cleanTag)) {
    return humanizedNotesCache.get(cleanTag);
  }

  const rawBody = String(body || '').trim();
  if (!rawBody) {
    const fb = [...DEFAULT_WHATS_NEW_FALLBACK];
    if (cleanTag) humanizedNotesCache.set(cleanTag, fb);
    return fb;
  }

  // 1. If release body already has an explicit user-facing section, use it directly.
  const explicitNotes = extractExplicitUserNotes(rawBody, 5)
    .map(sanitizeHumanBullet)
    .filter(isCleanHumanBullet);
  if (explicitNotes.length > 0) {
    if (cleanTag) humanizedNotesCache.set(cleanTag, explicitNotes);
    return explicitNotes;
  }

  // 2. Rewrite raw notes with fast LLM (Groq first, Gemini Flash-Lite fallback).
  const userPrompt = `RELEASE_TAG: ${cleanTag || 'latest'}\nRAW_NOTES:\n${rawBody.slice(0, 3500)}`;
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();

  if (groqKey) {
    const groqModels = [...new Set([
      String(env.GROQ_MODEL || 'openai/gpt-oss-20b').trim(),
      String(env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-120b').trim(),
    ].filter(Boolean))];
    for (const model of groqModels) {
      try {
        const resp = await fetchImpl('https://api.groq.com/openai/v1/chat/completions', {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${groqKey}`,
          },
          signal: AbortSignal.timeout(HUMANIZE_TIMEOUT_MS),
          body: JSON.stringify({
            model,
            temperature: 0.25,
            max_tokens: 450,
            response_format: { type: 'json_object' },
            messages: [
              { role: 'system', content: HUMANIZE_SYSTEM_PROMPT },
              { role: 'user', content: userPrompt },
            ],
          }),
        });
        if (!resp.ok) continue;
        const data = await resp.json().catch(() => null);
        const text = data?.choices?.[0]?.message?.content;
        const bullets = parseBulletsFromLlmJson(text);
        if (bullets.length > 0) {
          if (cleanTag) humanizedNotesCache.set(cleanTag, bullets);
          return bullets;
        }
      } catch {
        // try next model / fallback
      }
    }
  }

  if (geminiKey) {
    const geminiModels = [...new Set([
      String(env.GEMINI_MODEL || 'gemini-2.5-flash-lite').trim(),
      'gemini-2.5-flash',
    ].filter(Boolean))];
    for (const model of geminiModels) {
      try {
        const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(geminiKey)}`;
        const resp = await fetchImpl(url, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: AbortSignal.timeout(HUMANIZE_TIMEOUT_MS),
          body: JSON.stringify({
            system_instruction: { parts: [{ text: HUMANIZE_SYSTEM_PROMPT }] },
            contents: [{ role: 'user', parts: [{ text: userPrompt }] }],
            generationConfig: {
              temperature: 0.25,
              maxOutputTokens: 350,
              responseMimeType: 'application/json',
            },
          }),
        });
        if (!resp.ok) continue;
        const data = await resp.json().catch(() => null);
        const text = data?.candidates?.[0]?.content?.parts?.find((p) => p?.text && !p?.thought)?.text;
        const bullets = parseBulletsFromLlmJson(text);
        if (bullets.length > 0) {
          if (cleanTag) humanizedNotesCache.set(cleanTag, bullets);
          return bullets;
        }
      } catch {
        // try next model / fallback
      }
    }
  }

  // 3. Filter raw lines strictly against jargon; fall back cleanly if none are user-friendly.
  const filteredRaw = parseReleaseNotes(rawBody, 5)
    .map(sanitizeHumanBullet)
    .filter(isCleanHumanBullet);
  const result = filteredRaw.length > 0 ? filteredRaw : [...DEFAULT_WHATS_NEW_FALLBACK];
  if (cleanTag) humanizedNotesCache.set(cleanTag, result);
  return result;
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

  const notes = parseReleaseNotes(body, 5);
  return {
    latest_version_code: latestVersionCode,
    latest_version_name: latestVersionName,
    min_supported_version_code: forceUpdate ? latestVersionCode : 0,
    force_update: forceUpdate,
    apk_url: apkUrl,
    whats_new: notes.length > 0 ? notes : [...DEFAULT_WHATS_NEW_FALLBACK],
    release_notes: notes.length > 0 ? notes : [...DEFAULT_WHATS_NEW_FALLBACK],
  };
}

/**
 * Fetches latest GitHub Release for `GITHUB_REPO` (default `akshitonmars/Mimore`),
 * auto-humanizes release notes into plain-English bullets cached per `tag_name`,
 * and caches the response in memory for 60s while failing open.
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
    const whatsNew = await humanizeReleaseNotes(release?.body || '', {
      tagName: release?.tag_name || parsed.latest_version_name,
      env,
      fetchImpl,
    });
    const finalPayload = {
      ...parsed,
      whats_new: whatsNew,
      release_notes: whatsNew,
    };
    cachedVersionPayload = finalPayload;
    cachedVersionRepo = repo;
    cachedVersionAtMs = nowMs;
    return { status: 200, body: finalPayload };
  } catch (err) {
    console.warn('[updateManifest] GitHub releases/latest error:', err?.message || err);
    if (cachedVersionPayload && cachedVersionRepo === repo) {
      return { status: 200, body: cachedVersionPayload };
    }
    return { status: 200, body: emptyVersionPayload() };
  }
}
