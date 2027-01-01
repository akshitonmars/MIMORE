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

/**
 * In-memory registry tracking active live browser sessions so
 * POST /desk/session/control can pause, resume, or immediately release them.
 * NEVER store or log tokenized debugUrl values here.
 */
const activeSessionControls = new Map();

function sanitizeSessionId(raw) {
  const s = String(raw || '').trim();
  if (!s || s.length > 160) return '';
  if (!/^[a-zA-Z0-9_-]+$/.test(s)) return '';
  return s;
}

export function buildViewerUrls(rawDebugUrl) {
  const interactiveUrl = String(rawDebugUrl || '').trim();
  if (!interactiveUrl) return { viewOnlyUrl: '', interactiveUrl: '' };
  try {
    const parsed = new URL(interactiveUrl);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
      return { viewOnlyUrl: '', interactiveUrl: '' };
    }
    const viewOnly = new URL(parsed.toString());
    viewOnly.searchParams.set('interactive', 'false');
    return {
      viewOnlyUrl: viewOnly.toString(),
      interactiveUrl: parsed.toString(),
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

export function pauseLiveSession(sessionId, { ownerUserId = '' } = {}) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id' };
  const entry = activeSessionControls.get(id);
  if (entry && entry.ownerUserId && ownerUserId && entry.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  if (!entry) {
    // Allow pausing even if control request hits a warm worker before registration
    // (or record pause intent cleanly).
    const created = registerLiveSession(id, { ownerUserId });
    created.paused = true;
    created.pausedAt = Date.now();
    return { ok: true, paused: true, session_id: id, registered: false };
  }
  if (entry.released) {
    return { ok: false, status: 409, error: 'Session already released' };
  }
  entry.paused = true;
  entry.pausedAt = Date.now();
  return { ok: true, paused: true, session_id: id, registered: true };
}

export function resumeLiveSession(sessionId, { ownerUserId = '' } = {}) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id' };
  const entry = activeSessionControls.get(id);
  if (entry && entry.ownerUserId && ownerUserId && entry.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  if (!entry) {
    return { ok: true, paused: false, session_id: id, registered: false };
  }
  if (entry.released) {
    return { ok: false, status: 409, error: 'Session already released' };
  }
  entry.paused = false;
  entry.pausedAt = 0;
  resolveWaiters(entry, 'resumed');
  return { ok: true, paused: false, session_id: id, registered: true };
}

export async function waitWhileSessionPaused(
  sessionId,
  { signal = null, maxWaitMs = MAX_PAUSE_WAIT_MS } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { paused: false, resumed: false, released: false, timedOut: false, aborted: false };
  const entry = activeSessionControls.get(id);
  if (!entry) return { paused: false, resumed: false, released: false, timedOut: false, aborted: false };
  if (entry.released) return { paused: false, resumed: false, released: true, timedOut: false, aborted: false };
  if (!entry.paused) return { paused: false, resumed: false, released: false, timedOut: false, aborted: false };
  if (signal?.aborted) return { paused: true, resumed: false, released: false, timedOut: false, aborted: true };

  const waitOutcome = await new Promise((resolve) => {
    let settled = false;
    const finish = (reason) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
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
  });

  if (waitOutcome === 'timeout') {
    entry.paused = false;
    entry.pausedAt = 0;
  }

  return {
    paused: true,
    resumed: waitOutcome === 'resumed',
    released: waitOutcome === 'released' || entry.released,
    timedOut: waitOutcome === 'timeout',
    aborted: waitOutcome === 'aborted' || Boolean(signal?.aborted),
  };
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
  timeoutMs = LIVE_SESSION_CREATE_TIMEOUT_MS,
} = {}) {
  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, error: 'STEEL_API_KEY not configured' };
  }
  if (signal?.aborted) {
    return { ok: false, aborted: true, error: 'Aborted' };
  }

  const body = {
    blockAds: true,
    dimensions: { width: 1280, height: 800 },
    timeout: 300000,
    inactivityTimeout: 90000,
    debugConfig: {
      interactive: true,
      systemCursor: true,
    },
    stealthConfig: {
      humanizeInteractions: true,
    },
  };

  try {
    const resp = await fetchImpl(`${STEEL_API_BASE}/sessions`, {
      method: 'POST',
      headers: {
        'steel-api-key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(body),
      signal: mergeSteelSignal(signal, timeoutMs),
    });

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

    registerLiveSession(sessionId, { ownerUserId });
    return {
      ok: true,
      session_id: sessionId,
      view_only_url: viewOnlyUrl,
      interactive_url: interactiveUrl,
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
  { ownerUserId = '', env = process.env, fetchImpl = fetch } = {},
) {
  const id = sanitizeSessionId(sessionId);
  if (!id) return { ok: false, status: 400, error: 'Invalid session_id' };
  const entry = activeSessionControls.get(id);
  if (entry && entry.ownerUserId && ownerUserId && entry.ownerUserId !== ownerUserId) {
    return { ok: false, status: 403, error: 'Forbidden' };
  }
  if (entry) {
    entry.released = true;
    entry.paused = false;
    resolveWaiters(entry, 'released');
    activeSessionControls.delete(id);
  }
  const rel = await releaseSteelSession(id, { env, fetchImpl });
  return { ok: true, released: true, session_id: id, steel_released: Boolean(rel?.ok) };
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
      console.warn(`[steelBrowser] commands HTTP ${resp.status} for ${id}: ${String(data?.message || data?.error || rawText).slice(0, 120)}`);
      return {
        ok: false,
        status: resp.status,
        error: String(data?.message || data?.error || `HTTP ${resp.status}`).slice(0, 120),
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
