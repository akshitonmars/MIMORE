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
