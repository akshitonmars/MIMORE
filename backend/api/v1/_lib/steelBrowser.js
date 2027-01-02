/**
 * Steel.dev Browser Client (`POST https://api.steel.dev/v1/scrape`)
 * Primary server-side JS-rendering scraper + live screenshot source for Mimore Desk.
 *
 * - Uses `process.env.STEEL_API_KEY` with header `steel-api-key`.
 * - No artificial 10s sleep needed (unlike Cloudflare Free Tier).
 * - Normalizes `screenshot` (URL, data URI, or raw base64) -> raw base64 for `event: frame`.
 * - Falls back silently to `cloudflareBrowser.js` ONLY if `STEEL_API_KEY` is unset.
 * - Falls back cleanly to fast HTTP fetch + HTML-to-Markdown on errors / HTTP 429 (respects `retry-after`).
 */

import {
  detectBlockedOrLoginPage,
  extractDomain,
  extractSearchQueryFromUrl,
  fetchCloudflareSnapshot,
  fetchHttpPageMarkdown,
  filterRelevantLinks,
  isSafePublicHttpUrl,
  isSearchEngineUrl,
  truncateMarkdown,
} from './cloudflareBrowser.js';
import { getNeonConfig, getNeonSql } from './neon.js';

const STEEL_API_BASE = 'https://api.steel.dev/v1';
const DEFAULT_STEEL_TIMEOUT_MS = 22000;
const SCREENSHOT_FETCH_TIMEOUT_MS = 6500;
const MAX_MARKDOWN_CHARS = 12000;
const MAX_LINKS = 25;
const MAX_SCREENSHOT_BYTES = 2 * 1024 * 1024;
const MAX_SCREENSHOT_BASE64_CHARS = 2400000;

function stripDataUriPrefix(rawBase64) {
  const s = String(rawBase64 || '').trim();
  if (!s) return '';
  const commaIdx = s.indexOf(',');
  if (s.startsWith('data:') && commaIdx >= 0) {
    return s.slice(commaIdx + 1).replace(/\s+/g, '');
  }
  return s.replace(/\s+/g, '');
}

async function resolveScreenshotToBase64(screenshotField, { apiKey = '', fetchImpl = fetch } = {}) {
  if (!screenshotField) return '';

  // Object form: { url: "https://..." } or { data: "..." }
  let raw = '';
  if (typeof screenshotField === 'string') {
    raw = screenshotField.trim();
  } else if (typeof screenshotField === 'object') {
    raw = String(screenshotField.url || screenshotField.base64 || screenshotField.data || '').trim();
  }
  if (!raw) return '';

  if (raw.startsWith('data:')) {
    const cleaned = stripDataUriPrefix(raw);
    return cleaned.length <= MAX_SCREENSHOT_BASE64_CHARS ? cleaned : '';
  }

  if (raw.startsWith('http://') || raw.startsWith('https://')) {
    try {
      const headers = {};
      if (apiKey && /^https:\/\/(?:[^/]+\.)?steel\.dev\//i.test(raw)) {
        headers['steel-api-key'] = apiKey;
      }
      const resp = await fetchImpl(raw, {
        method: 'GET',
        headers,
        signal: AbortSignal.timeout(SCREENSHOT_FETCH_TIMEOUT_MS),
      });
      if (!resp.ok) return '';
      const contentLen = Number(resp.headers?.get?.('content-length') || 0);
      if (contentLen > MAX_SCREENSHOT_BYTES) return '';
      const buf = Buffer.from(await resp.arrayBuffer());
      if (buf.length === 0 || buf.length > MAX_SCREENSHOT_BYTES) return '';
      return buf.toString('base64');
    } catch {
      return '';
    }
  }

  const cleaned = raw.replace(/\s+/g, '');
  return cleaned.length <= MAX_SCREENSHOT_BASE64_CHARS ? cleaned : '';
}

function parseRetryAfterMs(headerVal) {
  if (!headerVal) return 0;
  const secs = Number(headerVal);
  if (Number.isFinite(secs) && secs > 0) return Math.min(3000, Math.round(secs * 1000));
  const dateMs = Date.parse(String(headerVal));
  if (Number.isFinite(dateMs)) {
    return Math.min(3000, Math.max(0, dateMs - Date.now()));
  }
  return 0;
}

/**
 * Normalizes Steel.dev `/v1/scrape` JSON payload into Desk's snapshot contract.
 */
export async function parseSteelScrapeResponse(
  payload,
  fallbackUrl = '',
  { apiKey = '', fetchImpl = fetch, httpStatus = 200, includeScreenshot = true } = {},
) {
  const data = payload && typeof payload === 'object' ? payload : {};
  const content = data.content && typeof data.content === 'object' ? data.content : {};
  const metadata = data.metadata && typeof data.metadata === 'object' ? data.metadata : {};

  const resolvedUrl = String(metadata.canonical || data.url || fallbackUrl || '').trim();
  const safeUrl = isSafePublicHttpUrl(resolvedUrl) ? resolvedUrl : fallbackUrl;
  const markdown = truncateMarkdown(
    content.markdown || content.readability || content.cleaned_html || '',
    MAX_MARKDOWN_CHARS,
  );
  const title = String(metadata.title || metadata.ogTitle || extractDomain(safeUrl)).trim().slice(0, 120);
  const links = filterRelevantLinks(data.links, safeUrl, MAX_LINKS);
  const effectiveStatus = Number(metadata.statusCode) || httpStatus || 200;

  let screenshotBase64 = '';
  if (includeScreenshot && data.screenshot) {
    screenshotBase64 = await resolveScreenshotToBase64(data.screenshot, { apiKey, fetchImpl });
  }

  const blockCheck = detectBlockedOrLoginPage({
    url: safeUrl,
    title,
    markdown,
    httpStatus: effectiveStatus,
  });

  if (blockCheck.needs_user_browser) {
    return {
      ok: false,
      needs_user_browser: true,
      reason: blockCheck.reason,
      fallback_url: safeUrl || fallbackUrl,
      url: safeUrl || fallbackUrl,
      title,
      screenshot_base64: screenshotBase64,
      markdown: '',
      links: [],
      status: effectiveStatus,
      source: 'steel',
    };
  }

  return {
    ok: true,
    needs_user_browser: false,
    reason: null,
    fallback_url: null,
    url: safeUrl || fallbackUrl,
    title,
    screenshot_base64: screenshotBase64,
    markdown,
    links,
    status: effectiveStatus,
    source: 'steel',
  };
}

/**
 * Scrapes a destination URL with Steel.dev `POST /v1/scrape` (Markdown + live screenshot + links).
 *
 * Fallback hierarchy:
 * 1. Search-engine URLs -> `redirect_to_search: true` (never scraped via headless browser)
 * 2. Missing `STEEL_API_KEY` -> silent fallback to `cloudflareBrowser.js`
 * 3. Steel HTTP 429 / error / timeout -> clean fallback to fast HTTP `fetch` + HTML-to-Markdown
 */
function mergeSteelSignal(externalSignal, timeoutMs) {
  const timeoutSignal = AbortSignal.timeout(timeoutMs);
  if (!externalSignal) return timeoutSignal;
  if (typeof AbortSignal.any === 'function') {
    return AbortSignal.any([externalSignal, timeoutSignal]);
  }
  const ctrl = new AbortController();
  const abort = (r) => ctrl.abort(r);
  if (externalSignal.aborted) abort(externalSignal.reason);
  else externalSignal.addEventListener('abort', () => abort(externalSignal.reason), { once: true });
  timeoutSignal.addEventListener('abort', () => abort(timeoutSignal.reason), { once: true });
  return ctrl.signal;
}

export async function fetchSteelScrape(
  targetUrl,
  {
    env = process.env,
    fetchImpl = fetch,
    signal = null,
    httpFallbackImpl = (u) => fetchHttpPageMarkdown(u, { fetchImpl, signal }),
    cloudflareFallbackImpl = (u, opts) => fetchCloudflareSnapshot(u, { env, fetchImpl, signal, httpFallbackImpl, ...opts }),
    timeoutMs = DEFAULT_STEEL_TIMEOUT_MS,
    screenshot = true,
    delayMs = 1000,
    preferHttpFallback = true,
    sleepFn = (ms) => new Promise((r) => setTimeout(r, ms)),
  } = {},
) {
  if (signal?.aborted) {
    return {
      ok: false,
      aborted: true,
      needs_user_browser: false,
      status: 499,
      error: 'Aborted',
      fallback_url: null,
      url: String(targetUrl || ''),
      title: '',
      screenshot_base64: '',
      markdown: '',
      links: [],
      source: 'steel',
    };
  }
  const cleanUrl = String(targetUrl || '').trim();
  if (!isSafePublicHttpUrl(cleanUrl)) {
    return {
      ok: false,
      needs_user_browser: false,
      status: 400,
      error: 'Desk can only browse public HTTP or HTTPS web pages.',
      fallback_url: null,
      url: cleanUrl,
      title: '',
      screenshot_base64: '',
      markdown: '',
      links: [],
      source: 'steel',
    };
  }

  if (isSearchEngineUrl(cleanUrl)) {
    return {
      ok: false,
      needs_user_browser: false,
      redirect_to_search: true,
      search_query: extractSearchQueryFromUrl(cleanUrl),
      status: 422,
      error: 'Search pages should use the fast search API instead of a headless browser.',
      fallback_url: cleanUrl,
      url: cleanUrl,
      title: extractDomain(cleanUrl),
      screenshot_base64: '',
      markdown: '',
      links: [],
      source: 'steel',
    };
  }

  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) {
    // Silent fallback ONLY when STEEL_API_KEY is missing.
    return cloudflareFallbackImpl(cleanUrl, { preferHttpIfRateLimited: preferHttpFallback });
  }

  const endpoint = `${STEEL_API_BASE}/scrape`;
  const payload = {
    url: cleanUrl,
    format: ['markdown'],
    screenshot: Boolean(screenshot),
    delay: Math.max(0, Math.min(5000, Number(delayMs) || 1000)),
  };

  const doScrape = () => fetchImpl(endpoint, {
    method: 'POST',
    headers: {
      'steel-api-key': apiKey,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(payload),
    signal: mergeSteelSignal(signal, timeoutMs),
  });

  try {
    let resp = await doScrape();

    // Respect `retry-after` once briefly on 429 before falling back cleanly to HTTP fetch.
    if (resp.status === 429 && !signal?.aborted) {
      const waitMs = parseRetryAfterMs(resp.headers?.get?.('retry-after'));
      if (waitMs > 0 && waitMs <= 2500) {
        await sleepFn(waitMs);
        if (!signal?.aborted) {
          resp = await doScrape();
        }
      }
    }
    if (signal?.aborted) {
      return { ok: false, aborted: true, needs_user_browser: false, status: 499, error: 'Aborted', fallback_url: cleanUrl, url: cleanUrl, title: extractDomain(cleanUrl), screenshot_base64: '', markdown: '', links: [], source: 'steel' };
    }

    const rawText = await resp.text().catch(() => '');
    let data = null;
    try {
      data = rawText ? JSON.parse(rawText) : null;
    } catch {
      data = null;
    }

    if (!resp.ok) {
      const errMsg = data?.message || data?.error || `HTTP ${resp.status}`;
      console.warn(`[steelBrowser] scrape HTTP ${resp.status} for ${extractDomain(cleanUrl)}:`, String(errMsg).slice(0, 140));

      if (preferHttpFallback && !signal?.aborted) {
        const fb = await httpFallbackImpl(cleanUrl);
        if (fb?.ok || fb?.needs_user_browser) return fb;
      }

      if (resp.status === 403) {
        return {
          ok: false,
          needs_user_browser: true,
          status: 403,
          reason: 'This site blocked automated browsing. Open it in your browser to continue.',
          error: 'This site blocked automated browsing.',
          fallback_url: cleanUrl,
          url: cleanUrl,
          title: extractDomain(cleanUrl),
          screenshot_base64: '',
          markdown: '',
          links: [],
          source: 'steel',
        };
      }

      return {
        ok: false,
        needs_user_browser: false,
        status: resp.status,
        error: `Couldn't scrape ${extractDomain(cleanUrl)} right now (${String(errMsg).slice(0, 80)}).`,
        fallback_url: cleanUrl,
        url: cleanUrl,
        title: extractDomain(cleanUrl),
        screenshot_base64: '',
        markdown: '',
        links: [],
        source: 'steel',
      };
    }

    const parsed = await parseSteelScrapeResponse(data, cleanUrl, {
      apiKey,
      fetchImpl,
      httpStatus: resp.status,
      includeScreenshot: screenshot,
    });

    if (!parsed.ok && !parsed.needs_user_browser && preferHttpFallback) {
      const fb = await httpFallbackImpl(cleanUrl);
      if (fb?.ok) return fb;
    }
    return parsed;
  } catch (err) {
    if (signal?.aborted) {
      return { ok: false, aborted: true, needs_user_browser: false, status: 499, error: 'Aborted', fallback_url: cleanUrl, url: cleanUrl, title: extractDomain(cleanUrl), screenshot_base64: '', markdown: '', links: [], source: 'steel' };
    }
    const isTimeout = err?.name === 'TimeoutError' || err?.name === 'AbortError' || /timeout|aborted/i.test(String(err?.message || ''));
    console.warn(`[steelBrowser] scrape exception (${isTimeout ? 'timeout' : err?.message || err}) for ${extractDomain(cleanUrl)}`);
    if (preferHttpFallback && !signal?.aborted) {
      const fb = await httpFallbackImpl(cleanUrl);
      if (fb?.ok) return fb;
    }
    return {
      ok: false,
      needs_user_browser: false,
      status: isTimeout ? 504 : 502,
      error: isTimeout
        ? `${extractDomain(cleanUrl)} took too long to load.`
        : `Couldn't reach ${extractDomain(cleanUrl)} right now.`,
      fallback_url: cleanUrl,
      url: cleanUrl,
      title: extractDomain(cleanUrl),
      screenshot_base64: '',
      markdown: '',
      links: [],
      source: 'steel',
    };
  }
}

// =============================================================================
// Live Interactive Steel.dev Sessions API + Commands API + Control Registry
// =============================================================================

const LIVE_SESSION_CREATE_TIMEOUT_MS = 14000;
const LIVE_COMMAND_TIMEOUT_MS = 18000;
const LIVE_SCREENSHOT_TIMEOUT_MS = 10000;
const LIVE_RELEASE_TIMEOUT_MS = 6000;
const MAX_PAUSE_WAIT_MS = 180_000; // 3 minutes max while human is in control
const CONTROL_POLL_INTERVAL_MS = 900;

/**
 * In-memory fast-path cache backed by Neon Postgres (`public.desk_live_sessions`)
 * so POST /desk/session/control and POST /desk/chat/stream stay synchronized even
 * across separate Vercel serverless instances.
 * NEVER store or log tokenized debugUrl values here.
 */
const activeSessionControls = new Map();
let deskSessionsTableReady = false;

function resolveOptionalSql(sqlOverride = null) {
  if (sqlOverride) return sqlOverride;
  try {
    if (!getNeonConfig().configured) return null;
    return getNeonSql();
  } catch {
    return null;
  }
}

async function ensureDeskSessionsTable(sql) {
  if (!sql || deskSessionsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.desk_live_sessions (
        session_id text PRIMARY KEY,
        owner_user_id uuid NOT NULL,
        status text NOT NULL DEFAULT 'running' CHECK (status IN ('running', 'paused', 'released')),
        current_url text NOT NULL DEFAULT '',
        updated_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    deskSessionsTableReady = true;
  } catch (err) {
    console.warn('[steelBrowser] desk_live_sessions ensure skipped:', String(err?.message || err).slice(0, 100));
  }
}

export async function upsertPersistedSessionState(
  sessionId,
  { ownerUserId = '', status = 'running', currentUrl = '', sql = null } = {},
) {
  const id = sanitizeSessionId(sessionId);
  const client = resolveOptionalSql(sql);
  if (!id || !client) return false;
  const safeStatus = (status === 'paused' || status === 'released') ? status : 'running';
  const safeOwner = String(ownerUserId || '').trim();
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(safeOwner)) {
    // Allow status update on existing row even if caller doesn't pass UUID
    try {
      await ensureDeskSessionsTable(client);
      await client`
        UPDATE public.desk_live_sessions
        SET status = ${safeStatus},
            current_url = CASE WHEN ${String(currentUrl || '')} <> '' THEN ${String(currentUrl || '').slice(0, 1000)} ELSE current_url END,
            updated_at = now()
        WHERE session_id = ${id}
      `;
      return true;
    } catch {
      return false;
    }
  }
  try {
    await ensureDeskSessionsTable(client);
    await client`
      INSERT INTO public.desk_live_sessions (session_id, owner_user_id, status, current_url, updated_at)
      VALUES (${id}, ${safeOwner}::uuid, ${safeStatus}, ${String(currentUrl || '').slice(0, 1000)}, now())
      ON CONFLICT (session_id) DO UPDATE
      SET status = CASE
            WHEN public.desk_live_sessions.owner_user_id = EXCLUDED.owner_user_id THEN EXCLUDED.status
            ELSE public.desk_live_sessions.status
          END,
          current_url = CASE
            WHEN public.desk_live_sessions.owner_user_id = EXCLUDED.owner_user_id AND EXCLUDED.current_url <> '' THEN EXCLUDED.current_url
            ELSE public.desk_live_sessions.current_url
          END,
          updated_at = now()
      WHERE public.desk_live_sessions.owner_user_id = EXCLUDED.owner_user_id
    `;
    return true;
  } catch (err) {
    console.warn('[steelBrowser] persist session state failed:', String(err?.message || err).slice(0, 100));
    return false;
  }
}

export async function readPersistedSessionState(sessionId, { sql = null } = {}) {
  const id = sanitizeSessionId(sessionId);
  const client = resolveOptionalSql(sql);
  if (!id || !client) return null;
  try {
    await ensureDeskSessionsTable(client);
    const [row] = await client`
      SELECT session_id, owner_user_id::text AS owner_user_id, status, current_url, updated_at
      FROM public.desk_live_sessions
      WHERE session_id = ${id}
      LIMIT 1
    `;
    if (!row) return null;
    return {
      id: row.session_id,
      ownerUserId: row.owner_user_id || '',
      status: row.status || 'running',
      currentUrl: row.current_url || '',
    };
  } catch {
    return null;
  }
}

const BOT_CHALLENGE_RE = /\b(just a moment|verify you are human|checking your browser|attention required|access denied|cloudflare|turnstile|cf[-_]?challenge|cf[-_]?ray|recaptcha|hcaptcha|are you a robot|security check|ddos protection|please wait while we verify)\b/i;

/**
 * Detects Cloudflare / Turnstile / bot verification interstitial screens
 * from page URL, title, visible markdown, or interactive snapshot text.
 */
export function detectBotChallenge({ url = '', title = '', markdown = '', snapshotText = '' } = {}) {
  const lowerUrl = String(url || '').toLowerCase();
  if (/challenges\.cloudflare\.com|\/cdn-cgi\/challenge-platform|\/captcha|\/challenge\//.test(lowerUrl)) {
    return { isChallenge: true, reason: 'cloudflare_url' };
  }
  const head = `${String(title || '')}\n${String(markdown || '').slice(0, 1400)}\n${String(snapshotText || '').slice(0, 1400)}`;
  if (BOT_CHALLENGE_RE.test(head)) {
    // Only flag short/challenge-like pages or explicit title/challenge widget hits
    const titleHit = /\b(just a moment|attention required|access denied|checking your browser|verify you are human|security check)\b/i.test(String(title || ''));
    const widgetHit = /\b(verify you are human|checking your browser|cf[-_]?turnstile|challenges\.cloudflare\.com|recaptcha|hcaptcha|are you a robot)\b/i.test(head);
    const shortDenied = /\baccess denied\b/i.test(head) && String(markdown || '').length < 1800;
    if (titleHit || widgetHit || shortDenied) {
      return { isChallenge: true, reason: titleHit ? 'challenge_title' : 'challenge_widget' };
    }
  }
  return { isChallenge: false, reason: null };
}

function sanitizeSessionId(raw) {
  const s = String(raw || '').trim();
  if (!s || s.length > 160) return '';
  if (!/^[a-zA-Z0-9_-]+$/.test(s)) return '';
  return s;
}

/**
 * Builds white-labeled viewer URLs from Steel's tokenized `session.debugUrl`.
 * Always appends `hideOverlay=true&hideInteractionDialog=true` so Steel's branded
 * splash screen and "Click to interact" overlay are completely hidden.
 */
export function buildViewerUrls(rawDebugUrl) {
  const raw = String(rawDebugUrl || '').trim();
  if (!raw) return { viewOnlyUrl: '', interactiveUrl: '' };
  try {
    const parsed = new URL(raw);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
      return { viewOnlyUrl: '', interactiveUrl: '' };
    }
    const viewOnly = new URL(parsed.toString());
    viewOnly.searchParams.set('interactive', 'false');
    viewOnly.searchParams.set('hideOverlay', 'true');
    viewOnly.searchParams.set('hideInteractionDialog', 'true');

    const interactive = new URL(parsed.toString());
    interactive.searchParams.set('hideOverlay', 'true');
    interactive.searchParams.set('hideInteractionDialog', 'true');

    return {
      viewOnlyUrl: viewOnly.toString(),
      interactiveUrl: interactive.toString(),
    };
  } catch {
    return { viewOnlyUrl: '', interactiveUrl: '' };
  }
}

export function registerLiveSession(sessionId, { ownerUserId = '' } = {}) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return null;
  const entry = {
    id,
    ownerUserId: String(ownerUserId || '').trim(),
    paused: false,
    released: false,
    pausedAt: 0,
    waiters: [],
  };
  activeSessionControls.set(id, entry);
  return entry;
}

function resolveWaiters(entry, reason) {
  if (!entry || !Array.isArray(entry.waiters) || entry.waiters.length === 0) return;
  const pending = entry.waiters.splice(0, entry.waiters.length);
  for (const fn of pending) {
    try {
      fn(reason);
    } catch {
      // ignore waiter error
    }
  }
}

export function getLiveSessionState(sessionId) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return null;
  const entry = activeSessionControls.get(id);
  if (!entry) return null;
  return {
    id: entry.id,
    ownerUserId: entry.ownerUserId,
    paused: entry.paused,
    released: entry.released,
    pausedAt: entry.pausedAt,
  };
}

export function isLiveSessionPaused(sessionId) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return false;
  return Boolean(activeSessionControls.get(id)?.paused);
}

export function isLiveSessionReleased(sessionId) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return false;
  return Boolean(activeSessionControls.get(id)?.released);
}

export async function syncLiveSessionState(sessionId, { sql = null } = {}) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return null;
  const persisted = await readPersistedSessionState(id, { sql });
  if (persisted) {
    let entry = activeSessionControls.get(id);
    if (!entry) {
      entry = registerLiveSession(id, { ownerUserId: persisted.ownerUserId });
    }
    if (persisted.status === 'released') {
      entry.released = true;
      entry.paused = false;
      resolveWaiters(entry, 'released');
    } else if (persisted.status === 'paused') {
      entry.paused = true;
      if (!entry.pausedAt) entry.pausedAt = Date.now();
    } else if (persisted.status === 'running' && entry.paused) {
      entry.paused = false;
      entry.pausedAt = 0;
      resolveWaiters(entry, 'resumed');
    }
    return { status: persisted.status, ownerUserId: persisted.ownerUserId, currentUrl: persisted.currentUrl };
  }
  const local = activeSessionControls.get(id);
  if (!local) return null;
  return {
    status: local.released ? 'released' : (local.paused ? 'paused' : 'running'),
    ownerUserId: local.ownerUserId,
    currentUrl: '',
  };
}

export async function pauseLiveSession(sessionId, { ownerUserId = '', currentUrl = '', sql = null } = {}) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id' };
  const entry = activeSessionControls.get(id);
  if (entry && entry.ownerUserId && ownerUserId && entry.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  // Also enforce ownership against persisted Neon row when hitting a different Vercel instance
  const persisted = await readPersistedSessionState(id, { sql });
  if (persisted && persisted.ownerUserId && ownerUserId && persisted.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  if (entry?.released || persisted?.status === 'released') {
    return { ok: false, status: 409, error: 'Session already released' };
  }
  if (!entry) {
    const created = registerLiveSession(id, { ownerUserId: ownerUserId || persisted?.ownerUserId || '' });
    created.paused = true;
    created.pausedAt = Date.now();
  } else {
    entry.paused = true;
    entry.pausedAt = Date.now();
  }
  await upsertPersistedSessionState(id, {
    ownerUserId: ownerUserId || entry?.ownerUserId || persisted?.ownerUserId || '',
    status: 'paused',
    currentUrl,
    sql,
  });
  return { ok: true, paused: true, status: 'paused', session_id: id, registered: Boolean(entry) };
}

export async function resumeLiveSession(sessionId, { ownerUserId = '', currentUrl = '', sql = null } = {}) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id' };
  const entry = activeSessionControls.get(id);
  if (entry && entry.ownerUserId && ownerUserId && entry.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  const persisted = await readPersistedSessionState(id, { sql });
  if (persisted && persisted.ownerUserId && ownerUserId && persisted.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  if (entry?.released || persisted?.status === 'released') {
    return { ok: false, status: 409, error: 'Session already released' };
  }
  if (entry) {
    entry.paused = false;
    entry.pausedAt = 0;
    resolveWaiters(entry, 'resumed');
  }
  await upsertPersistedSessionState(id, {
    ownerUserId: ownerUserId || entry?.ownerUserId || persisted?.ownerUserId || '',
    status: 'running',
    currentUrl,
    sql,
  });
  return { ok: true, paused: false, status: 'running', session_id: id, registered: Boolean(entry) };
}

export async function waitWhileSessionPaused(
  sessionId,
  { signal = null, maxWaitMs = MAX_PAUSE_WAIT_MS, sql = null, pollIntervalMs = CONTROL_POLL_INTERVAL_MS } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { paused: false, resumed: false, released: false, timedOut: false, aborted: false };

  // Sync from Neon first in case `pause` or `release` hit a different Vercel instance.
  const synced = await syncLiveSessionState(id, { sql });
  let entry = activeSessionControls.get(id);
  if (!entry) return { paused: false, resumed: false, released: synced?.status === 'released', timedOut: false, aborted: false };
  if (entry.released || synced?.status === 'released') return { paused: false, resumed: false, released: true, timedOut: false, aborted: false };
  if (!entry.paused && synced?.status !== 'paused') return { paused: false, resumed: false, released: false, timedOut: false, aborted: false };
  if (signal?.aborted) return { paused: true, resumed: false, released: false, timedOut: false, aborted: true };

  const waitOutcome = await new Promise((resolve) => {
    let settled = false;
    let pollTimer = null;
    const finish = (reason) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (pollTimer) clearInterval(pollTimer);
      if (signal && onAbort) {
        try {
          signal.removeEventListener('abort', onAbort);
        } catch {
          // ignore
        }
      }
      const idx = entry.waiters.indexOf(finish);
      if (idx >= 0) entry.waiters.splice(idx, 1);
      resolve(reason);
    };
    const onAbort = () => finish('aborted');
    const timer = setTimeout(() => finish('timeout'), Math.max(100, Math.min(MAX_PAUSE_WAIT_MS, maxWaitMs)));
    if (signal) signal.addEventListener('abort', onAbort, { once: true });
    entry.waiters.push(finish);

    // Cross-instance DB poll so resume/release from another Vercel worker wakes us within <1s.
    if (resolveOptionalSql(sql)) {
      pollTimer = setInterval(async () => {
        if (settled) return;
        const p = await readPersistedSessionState(id, { sql });
        if (!p || settled) return;
        if (p.status === 'released') {
          entry.released = true;
          entry.paused = false;
          finish('released');
        } else if (p.status === 'running') {
          entry.paused = false;
          entry.pausedAt = 0;
          finish('resumed');
        }
      }, Math.max(250, pollIntervalMs));
    }
  });

  if (waitOutcome === 'timeout') {
    entry.paused = false;
    entry.pausedAt = 0;
    await upsertPersistedSessionState(id, { ownerUserId: entry.ownerUserId, status: 'running', sql });
  }

  return {
    paused: true,
    resumed: waitOutcome === 'resumed',
    released: waitOutcome === 'released' || entry.released,
    timedOut: waitOutcome === 'timeout',
    aborted: waitOutcome === 'aborted' || Boolean(signal?.aborted),
  };
}

/**
 * Waits up to `windowMs` (default 12s) on a Cloudflare/bot challenge screen
 * to see if the user taps "Take control".
 * - If user taps Take control -> stays paused until Done, resume Desk.
 * - If user doesn't tap within 12s -> returns `{ timedOut: true, userTookControl: false }`
 *   so Desk pivots cleanly to alternative sources.
 */
export async function waitForChallengeTakeoverWindow(
  sessionId,
  { signal = null, windowMs = 12000, sql = null, pollIntervalMs = 500, maxPauseWaitMs = MAX_PAUSE_WAIT_MS } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { userTookControl: false, resumed: false, released: false, timedOut: true, aborted: false };
  const deadline = Date.now() + Math.max(200, windowMs);

  while (Date.now() < deadline) {
    if (signal?.aborted) {
      return { userTookControl: false, resumed: false, released: false, timedOut: false, aborted: true };
    }
    const synced = await syncLiveSessionState(id, { sql });
    if (synced?.status === 'released' || isLiveSessionReleased(id)) {
      return { userTookControl: false, resumed: false, released: true, timedOut: false, aborted: false };
    }
    if (synced?.status === 'paused' || isLiveSessionPaused(id)) {
      const waitRes = await waitWhileSessionPaused(id, { signal, maxWaitMs: maxPauseWaitMs, sql });
      return {
        userTookControl: true,
        resumed: waitRes.resumed,
        released: waitRes.released,
        timedOut: waitRes.timedOut,
        aborted: waitRes.aborted,
      };
    }
    await new Promise((r) => setTimeout(r, Math.min(pollIntervalMs, Math.max(50, deadline - Date.now()))));
  }

  return { userTookControl: false, resumed: false, released: false, timedOut: true, aborted: false };
}

export function unregisterLiveSession(sessionId) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return;
  const entry = activeSessionControls.get(id);
  if (!entry) return;
  entry.released = true;
  entry.paused = false;
  resolveWaiters(entry, 'released');
  activeSessionControls.delete(id);
}

/**
 * Creates a headful interactive Steel.dev session with live WebRTC viewer URLs.
 * Never logs `debugUrl` or any tokenized query string.
 */
export async function createSteelLiveSession({
  env = process.env,
  fetchImpl = fetch,
  signal = null,
  ownerUserId = '',
  profileId = '',
  persistProfile = false,
  blockAds = true,
  inactivityTimeout = 90000,
  timeoutMs = LIVE_SESSION_CREATE_TIMEOUT_MS,
  onProfileUsed = null,
  onProfileExpired = null,
} = {}) {
  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, error: 'STEEL_API_KEY not configured' };
  }
  if (signal?.aborted) {
    return { ok: false, aborted: true, error: 'Aborted' };
  }

  const cleanProfileId = String(profileId || '').trim();
  const safeProfileId = cleanProfileId && /^[a-zA-Z0-9_-]{1,128}$/.test(cleanProfileId) ? cleanProfileId : '';

  const postSession = async (attachProfileId, shouldPersist) => {
    const body = {
      ...(attachProfileId ? { profileId: attachProfileId, persistProfile: Boolean(shouldPersist) } : {}),
      blockAds: Boolean(blockAds),
      dimensions: { width: 1280, height: 800 },
      timeout: 300000,
      inactivityTimeout: Math.max(30000, Math.min(300000, Number(inactivityTimeout) || 90000)),
      debugConfig: {
        interactive: true,
        systemCursor: true,
      },
      stealthConfig: {
        humanizeInteractions: true,
      },
    };
    const resp = await fetchImpl(`${STEEL_API_BASE}/sessions`, {
      method: 'POST',
      headers: {
        'steel-api-key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(body),
      signal: mergeSteelSignal(signal, timeoutMs),
    });
    return resp;
  };

  try {
    let usedProfileId = safeProfileId;
    let usedPersist = Boolean(safeProfileId && persistProfile);
    let resp = await postSession(usedProfileId, usedPersist);

    // Resilient profile fallback: never crash a Desk run if profile is UPLOADING (409) or expired (404).
    if (usedProfileId && (resp.status === 404 || resp.status === 409)) {
      const failStatus = resp.status;
      console.warn(`[steelBrowser] profile ${usedProfileId} rejected with HTTP ${failStatus}; retrying without profileId.`);
      if (failStatus === 404 && typeof onProfileExpired === 'function') {
        try {
          await onProfileExpired(usedProfileId);
        } catch {
          // ignore cleanup failure
        }
      }
      usedProfileId = '';
      usedPersist = false;
      if (signal?.aborted) {
        return { ok: false, aborted: true, error: 'Aborted' };
      }
      resp = await postSession('', false);
    }

    if (!resp.ok) {
      const errTxt = await resp.text().catch(() => '');
      console.warn(`[steelBrowser] live session create HTTP ${resp.status}: ${errTxt.slice(0, 120)}`);
      return { ok: false, status: resp.status, error: `HTTP ${resp.status}` };
    }

    const session = await resp.json().catch(() => null);
    const sessionId = sanitizeSessionId(session?.id);
    const { viewOnlyUrl, interactiveUrl } = buildViewerUrls(session?.debugUrl);

    if (!sessionId || !viewOnlyUrl || !interactiveUrl) {
      if (sessionId) {
        await releaseSteelSession(sessionId, { env, fetchImpl });
      }
      return { ok: false, error: 'Missing id or debugUrl from Steel session response' };
    }

    if (usedProfileId && typeof onProfileUsed === 'function') {
      try {
        await onProfileUsed(usedProfileId);
      } catch {
        // never block live session start on last_used_at timestamp update
      }
    }

    registerLiveSession(sessionId, { ownerUserId });
    await upsertPersistedSessionState(sessionId, { ownerUserId, status: 'running' });
    return {
      ok: true,
      session_id: sessionId,
      view_only_url: viewOnlyUrl,
      interactive_url: interactiveUrl,
      profile_id_active: usedProfileId || null,
      persist_profile: usedPersist,
    };
  } catch (err) {
    if (signal?.aborted) {
      return { ok: false, aborted: true, error: 'Aborted' };
    }
    console.warn(`[steelBrowser] live session create error: ${String(err?.message || err).slice(0, 120)}`);
    return { ok: false, error: 'Session creation failed' };
  }
}

/**
 * Releases a Steel.dev session immediately to protect credits.
 * Safe, idempotent, never throws.
 */
export async function releaseSteelSession(
  sessionId,
  { env = process.env, fetchImpl = fetch, timeoutMs = LIVE_RELEASE_TIMEOUT_MS } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, error: 'Invalid session_id' };

  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) return { ok: false, error: 'STEEL_API_KEY not configured' };

  try {
    const resp = await fetchImpl(`${STEEL_API_BASE}/sessions/${encodeURIComponent(id)}/release`, {
      method: 'POST',
      headers: {
        'steel-api-key': apiKey,
        'Content-Type': 'application/json',
      },
      body: '{}',
      signal: AbortSignal.timeout(timeoutMs),
    });
    return { ok: resp.ok, status: resp.status };
  } catch (err) {
    console.warn(`[steelBrowser] release error for ${id}: ${String(err?.message || err).slice(0, 100)}`);
    return { ok: false, error: 'Release request failed' };
  }
}

export async function releaseLiveSession(
  sessionId,
  { ownerUserId = '', env = process.env, fetchImpl = fetch, sql = null } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id' };
  const entry = activeSessionControls.get(id);
  if (entry && entry.ownerUserId && ownerUserId && entry.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  const persisted = await readPersistedSessionState(id, { sql });
  if (persisted && persisted.ownerUserId && ownerUserId && persisted.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  if (entry) {
    entry.released = true;
    entry.paused = false;
    resolveWaiters(entry, 'released');
    activeSessionControls.delete(id);
  }
  await upsertPersistedSessionState(id, {
    ownerUserId: ownerUserId || entry?.ownerUserId || persisted?.ownerUserId || '',
    status: 'released',
    sql,
  });
  const rel = await releaseSteelSession(id, { env, fetchImpl });
  return { ok: true, released: true, status: 'released', session_id: id, steel_released: Boolean(rel?.ok) };
}

/**
 * Executes one or more browser actions via Steel's HTTP Commands API:
 * POST https://api.steel.dev/v1/sessions/{sessionId}/commands
 */
export async function sendSteelCommands(
  sessionId,
  commands,
  { env = process.env, fetchImpl = fetch, signal = null, timeoutMs = LIVE_COMMAND_TIMEOUT_MS } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id', results: [] };
  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) return { ok: false, status: 503, error: 'STEEL_API_KEY not configured', results: [] };
  const list = Array.isArray(commands) ? commands.filter(Boolean) : [];
  if (list.length === 0) return { ok: true, status: 200, results: [] };
  if (signal?.aborted || isLiveSessionReleased(id)) {
    return { ok: false, aborted: true, status: 499, error: 'Aborted', results: [] };
  }

  try {
    const resp = await fetchImpl(`${STEEL_API_BASE}/sessions/${encodeURIComponent(id)}/commands`, {
      method: 'POST',
      headers: {
        'steel-api-key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ commands: list }),
      signal: mergeSteelSignal(signal, timeoutMs),
    });

    const rawText = await resp.text().catch(() => '');
    let data = null;
    try {
      data = rawText ? JSON.parse(rawText) : null;
    } catch {
      data = null;
    }

    if (!resp.ok) {
      const errVal = data?.message || data?.error || rawText;
      const errStr = typeof errVal === 'string' ? errVal : JSON.stringify(errVal);
      console.warn(`[steelBrowser] commands HTTP ${resp.status} for ${id}: ${String(errStr).slice(0, 160)}`);
      return {
        ok: false,
        status: resp.status,
        error: String(errStr || `HTTP ${resp.status}`).slice(0, 120),
        results: [],
      };
    }

    const results = Array.isArray(data?.results)
      ? data.results
      : Array.isArray(data?.data)
        ? data.data
        : Array.isArray(data)
          ? data
          : data ? [data] : [];
    return { ok: true, status: resp.status, results, raw: data };
  } catch (err) {
    if (signal?.aborted || isLiveSessionReleased(id)) {
      return { ok: false, aborted: true, status: 499, error: 'Aborted', results: [] };
    }
    console.warn(`[steelBrowser] commands error for ${id}: ${String(err?.message || err).slice(0, 100)}`);
    return { ok: false, status: 502, error: 'Commands request failed', results: [] };
  }
}

/**
 * Injects a subtle soft terracotta outline ring fading over 450ms around the target element
 * before clicking or filling so users watching the live WebRTC stream clearly see what Desk taps.
 */
export function buildHighlightPulseScript({ label = '', selector = '' } = {}) {
  const safeSelector = JSON.stringify(String(selector || '').slice(0, 240));
  const safeLabel = JSON.stringify(String(label || '').trim().toLowerCase().slice(0, 80));
  return `(() => {
    try {
      const sel = ${safeSelector};
      const lbl = ${safeLabel};
      let el = null;
      if (sel) {
        try { el = document.querySelector(sel); } catch (_) {}
      }
      if (!el && lbl) {
        const nodes = document.querySelectorAll('a,button,input,textarea,[role="button"],[role="tab"],[role="link"]');
        for (const n of nodes) {
          const t = (n.innerText || n.getAttribute('aria-label') || n.getAttribute('placeholder') || '').trim().toLowerCase();
          if (t && (t === lbl || t.includes(lbl))) { el = n; break; }
        }
      }
      if (!el && document.activeElement && document.activeElement !== document.body) {
        el = document.activeElement;
      }
      if (!el || typeof el.getBoundingClientRect !== 'function') return false;
      const r = el.getBoundingClientRect();
      if (r.width < 2 || r.height < 2) return false;
      const ring = document.createElement('div');
      ring.style.cssText = [
        'position:fixed',
        'left:' + Math.max(0, r.left - 4) + 'px',
        'top:' + Math.max(0, r.top - 4) + 'px',
        'width:' + (r.width + 8) + 'px',
        'height:' + (r.height + 8) + 'px',
        'border:2.5px solid rgba(217,107,67,0.88)',
        'box-shadow:0 0 0 6px rgba(217,107,67,0.20)',
        'border-radius:10px',
        'pointer-events:none',
        'z-index:2147483647',
        'opacity:1',
        'transform:scale(0.96)',
        'transition:opacity 450ms ease-out,transform 450ms ease-out',
      ].join(';');
      document.documentElement.appendChild(ring);
      requestAnimationFrame(() => {
        ring.style.opacity = '0';
        ring.style.transform = 'scale(1.06)';
      });
      setTimeout(() => ring.remove(), 480);
      return true;
    } catch (_) {
      return false;
    }
  })()`;
}

export const EXTRACT_PAGE_DOM_SCRIPT = `(() => {
  try {
    const title = String(document.title || '').trim().slice(0, 140);
    const url = String(location.href || '').trim();
    const text = String((document.body && document.body.innerText) || '')
      .replace(/[ \\t]+/g, ' ')
      .replace(/\\n{3,}/g, '\\n\\n')
      .trim()
      .slice(0, 11000);
    const links = [];
    const seen = new Set();
    for (const a of Array.from(document.querySelectorAll('a[href]')).slice(0, 80)) {
      const href = a.href || '';
      if (!/^https?:\\/\\//i.test(href)) continue;
      const clean = href.split('#')[0];
      if (seen.has(clean)) continue;
      seen.add(clean);
      const t = (a.innerText || a.getAttribute('aria-label') || '').replace(/\\s+/g, ' ').trim().slice(0, 80);
      if (t.length >= 2) links.push({ title: t, url: clean });
      if (links.length >= 20) break;
    }
    const maxScroll = Math.max(0, (document.documentElement.scrollHeight || 0) - window.innerHeight);
    return { title, url, text, links, maxScroll };
  } catch (e) {
    return { title: '', url: String(location.href || ''), text: '', links: [], maxScroll: 0 };
  }
})()`;

/**
 * Highlights a target element softly and then clicks or fills via Steel Commands API.
 */
export async function highlightAndActInSession(
  sessionId,
  { action = 'click', target = '', value = '', label = '', selector = '' } = {},
  opts = {},
) {
  const cmds = [];
  if (label || selector) {
    cmds.push({ command: 'evaluate', script: buildHighlightPulseScript({ label, selector }) });
  }
  if (action === 'fill' && target) {
    cmds.push({ command: 'fill', target, value: String(value || '') });
  } else if (action === 'click' && target) {
    cmds.push({ command: 'click', target });
  }
  if (cmds.length === 0) return { ok: false, results: [] };
  return sendSteelCommands(sessionId, cmds, opts);
}

/**
 * Extracts snapshot text + interactive refs from a running live session via Commands API.
 */
export async function captureLiveSessionSnapshot(
  sessionId,
  { env = process.env, fetchImpl = fetch, signal = null, fallbackUrl = '' } = {},
) {
  const res = await sendSteelCommands(
    sessionId,
    [
      { command: 'snapshot', interactive: true },
      { command: 'evaluate', script: EXTRACT_PAGE_DOM_SCRIPT },
    ],
    { env, fetchImpl, signal },
  );

  if (!res.ok) {
    return { ok: false, status: res.status, error: res.error, url: fallbackUrl, title: '', markdown: '', links: [], snapshotText: '', maxScroll: 0 };
  }

  let snapshotText = '';
  let evalObj = null;
  for (const r of res.results) {
    const val = r?.result ?? r?.value ?? r?.data ?? r;
    if (typeof val === 'string' && !snapshotText) {
      snapshotText = val;
    } else if (val && typeof val === 'object') {
      if (typeof val.snapshot === 'string' && !snapshotText) snapshotText = val.snapshot;
      if (typeof val.text === 'string' || typeof val.url === 'string') evalObj = val;
    }
  }

  const pageUrl = String(evalObj?.url || fallbackUrl || '').trim();
  const safeUrl = isSafePublicHttpUrl(pageUrl) ? pageUrl : fallbackUrl;
  const title = String(evalObj?.title || extractDomain(safeUrl)).trim().slice(0, 120);
  const rawBody = String(evalObj?.text || snapshotText || '').trim();
  const markdown = truncateMarkdown(rawBody, MAX_MARKDOWN_CHARS);
  const links = filterRelevantLinks(evalObj?.links || [], safeUrl, MAX_LINKS);
  const maxScroll = Math.max(0, Number(evalObj?.maxScroll) || 0);

  const blockCheck = detectBlockedOrLoginPage({ url: safeUrl, title, markdown, httpStatus: 200 });
  return {
    ok: !blockCheck.needs_user_browser && markdown.length > 0,
    needs_user_browser: blockCheck.needs_user_browser,
    reason: blockCheck.reason || null,
    url: safeUrl,
    fallback_url: safeUrl,
    title,
    markdown,
    links,
    snapshotText: snapshotText.slice(0, 6000),
    maxScroll,
    source: 'steel',
  };
}

/**
 * Captures a final compressed JPEG screenshot from a live Steel session so completed
 * Desk threads retain a clean static thumbnail in History after the live browser closes.
 * Prefers Steel's `/v1/sessions/{id}/computer` (`take_screenshot`), falling back to `/v1/screenshot`.
 */
export async function captureSteelSessionScreenshot(
  sessionId,
  { env = process.env, fetchImpl = fetch, signal = null, targetUrl = '' } = {},
) {
  const id = sanitizeSessionId(sessionId);
  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) return '';

  // 1. Live session computer screenshot (exact final state including any user logins/scroll)
  if (id) {
    try {
      const resp = await fetchImpl(`${STEEL_API_BASE}/sessions/${encodeURIComponent(id)}/computer`, {
        method: 'POST',
        headers: {
          'steel-api-key': apiKey,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ action: 'take_screenshot' }),
        signal: mergeSteelSignal(signal, LIVE_SCREENSHOT_TIMEOUT_MS),
      });
      if (resp.ok) {
        const data = await resp.json().catch(() => null);
        const raw = data?.base64_image || data?.image || data?.screenshot || '';
        const cleaned = stripDataUriPrefix(raw);
        if (cleaned && cleaned.length <= MAX_SCREENSHOT_BASE64_CHARS) {
          return cleaned;
        }
      }
    } catch {
      // fall through cleanly to /v1/screenshot
    }
  }

  // 2. Fallback: stateless /v1/screenshot for the target URL
  const safeTarget = isSafePublicHttpUrl(targetUrl) ? targetUrl : '';
  if (safeTarget && !signal?.aborted) {
    try {
      const resp = await fetchImpl(`${STEEL_API_BASE}/screenshot`, {
        method: 'POST',
        headers: {
          'steel-api-key': apiKey,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ url: safeTarget }),
        signal: mergeSteelSignal(signal, LIVE_SCREENSHOT_TIMEOUT_MS),
      });
      if (resp.ok) {
        const ct = String(resp.headers?.get?.('content-type') || '').toLowerCase();
        if (ct.startsWith('image/')) {
          const buf = Buffer.from(await resp.arrayBuffer());
          if (buf.length > 0 && buf.length <= MAX_SCREENSHOT_BYTES) {
            return buf.toString('base64');
          }
        } else {
          const data = await resp.json().catch(() => null);
          const resolved = await resolveScreenshotToBase64(data?.screenshot || data?.url || data?.image || '', { apiKey, fetchImpl });
          if (resolved) return resolved;
        }
      }
    } catch {
      // ignore fallback screenshot failure
    }
  }
  return '';
}

/**
 * Picks a calm, high-signal tab/pricing/specs link ref from a Steel interactive snapshot
 * (e.g. "Pricing", "Specifications", "Specs", "Docs") so live browsing visibly explores the page.
 */
export function pickInteractiveExploreTarget(snapshotText) {
  const text = String(snapshotText || '');
  if (!text) return null;
  const INTEREST_RE = /\b(pricing|plans|specifications|specs|features|benchmarks|compare|details|overview|docs)\b/i;
  const SKIP_RE = /\b(sign\s*in|log\s*in|login|register|sign\s*up|checkout|buy\s*now|subscribe|cookie|accept|privacy|terms)\b/i;
  const lines = text.split('\n');
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || SKIP_RE.test(trimmed)) continue;
    if (!INTEREST_RE.test(trimmed)) continue;
    const refMatch = trimmed.match(/\[?ref=([a-z0-9_-]+)\]?/i) || trimmed.match(/\[([e#]?\d+)\]/i);
    if (!refMatch) continue;
    const labelMatch = trimmed.match(/"([^"]{3,48})"/);
    const label = labelMatch ? labelMatch[1] : trimmed.replace(/\[[^\]]+\]/g, '').trim().slice(0, 40);
    return { ref: refMatch[1], label };
  }
  return null;
}
