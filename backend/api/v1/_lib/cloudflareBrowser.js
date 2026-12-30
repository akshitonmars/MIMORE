/**
 * Server-side Cloudflare Browser Run `/snapshot` REST client with:
 * - Search-engine guard (never sends DuckDuckGo / Google Search URLs to Browser Run)
 * - Free-tier pacing guard (1 req / 10.5s via `lastCfSnapshotAt`)
 * - Automatic server-side HTTP fetch + HTML-to-Markdown fallback when paced or on HTTP 429
 * - Safe URL validation, markdown truncation, link filtering, and bot/login detection
 *
 * Uses existing Vercel environment variables:
 * - CLOUDFLARE_ACCOUNT_ID
 * - CLOUDFLARE_API_TOKEN
 */

const DEFAULT_SNAPSHOT_TIMEOUT_MS = 19000;
const HTTP_FALLBACK_TIMEOUT_MS = 9000;
const MAX_MARKDOWN_CHARS = 12000;
const MAX_LINKS = 25;
const MAX_SCREENSHOT_BASE64_CHARS = 1600000;
export const CF_MIN_INTERVAL_MS = 10500;

let lastCfSnapshotAt = 0;

export function resetCfRateLimitForTests() {
  lastCfSnapshotAt = 0;
}

export function getLastCfSnapshotAt() {
  return lastCfSnapshotAt;
}

const CHALLENGE_OR_LOGIN_RE = /\b(just a moment\.\.\.|checking your browser before accessing|cf-browser-verification|attention required!?\s*\|\s*cloudflare|captcha|recaptcha|hcaptcha|turnstile|verify you are human|are you a robot|sign in to continue|log in to continue|sign in to your account|enter (?:your )?otp|one[- ]time password|two[- ]factor|2fa verification|proceed to checkout|complete payment|place your order|pay now|card number|cvv|access denied|request blocked)\b/i;

const BLOCKED_URL_RE = /\/(checkout|payment|billing\/pay|challenge\/|captcha|cdn-cgi\/challenge)/i;

const NON_CONTENT_EXT_RE = /\.(?:png|jpe?g|gif|webp|svg|ico|css|js|mjs|woff2?|ttf|eot|mp4|webm|mp3|zip|gz|exe|apk)(?:[?#]|$)/i;

const LOW_VALUE_HOST_RE = /(?:^|\.)(?:doubleclick\.net|googlesyndication\.com|googleadservices\.com|googletagmanager\.com|facebook\.com\/sharer|twitter\.com\/intent|x\.com\/intent|pinterest\.com\/pin|addtoany\.com|mailto:)/i;

/**
 * Identifies search-engine result pages that trigger datacenter bot CAPTCHAs on Browser Run.
 */
export function isSearchEngineUrl(rawUrl) {
  let parsed;
  try {
    parsed = new URL(String(rawUrl || '').trim());
  } catch {
    return false;
  }
  const host = parsed.hostname.toLowerCase().replace(/^www\./, '');
  const path = parsed.pathname.toLowerCase();
  if (host === 'html.duckduckgo.com' || host === 'lite.duckduckgo.com') return true;
  if (host === 'duckduckgo.com' && (parsed.searchParams.has('q') || path === '/html/' || path === '/')) {
    return parsed.searchParams.has('q');
  }
  if (/^google\.[a-z.]+$/.test(host) && path.startsWith('/search')) return true;
  if (host === 'bing.com' && path.startsWith('/search')) return true;
  if (host === 'search.yahoo.com' || host === 'search.brave.com') return true;
  return false;
}

/**
 * Extracts query string from a search-engine URL so Desk can route it to fast text search.
 */
export function extractSearchQueryFromUrl(rawUrl) {
  try {
    const parsed = new URL(String(rawUrl || '').trim());
    const q = parsed.searchParams.get('q') || parsed.searchParams.get('p') || '';
    return q.trim().slice(0, 200);
  } catch {
    return '';
  }
}

/**
 * Validates that a target URL is safe public HTTP(S) (prevents SSRF against local/internal hosts).
 */
export function isSafePublicHttpUrl(rawUrl) {
  let parsed;
  try {
    parsed = new URL(String(rawUrl || '').trim());
  } catch {
    return false;
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return false;
  const host = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, '');
  if (!host || host === 'localhost' || host.endsWith('.localhost') || host.endsWith('.local')) {
    return false;
  }
  if (host === '::1' || host === '0.0.0.0' || host.startsWith('fe80:') || host.startsWith('fc') || host.startsWith('fd')) {
    return false;
  }
  const ipv4 = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (ipv4) {
    const [, a, b] = ipv4.map(Number);
    if (a === 10 || a === 127 || a === 0) return false;
    if (a === 169 && b === 254) return false;
    if (a === 192 && b === 168) return false;
    if (a === 172 && b >= 16 && b <= 31) return false;
  }
  return true;
}

export function extractDomain(rawUrl) {
  try {
    return new URL(String(rawUrl || '')).hostname.replace(/^www\./i, '');
  } catch {
    return String(rawUrl || 'Source').slice(0, 60);
  }
}

function stripDataUriPrefix(rawBase64) {
  const s = String(rawBase64 || '').trim();
  if (!s) return '';
  const commaIdx = s.indexOf(',');
  if (s.startsWith('data:') && commaIdx >= 0) {
    return s.slice(commaIdx + 1).replace(/\s+/g, '');
  }
  return s.replace(/\s+/g, '');
}

function inferTitleFromMarkdown(markdown, fallbackUrl) {
  const text = String(markdown || '');
  const h1Match = text.match(/^\s*#\s+([^\n]{2,120})/m);
  if (h1Match) return h1Match[1].replace(/[*_`#[\]]+/g, '').trim().slice(0, 120);
  return extractDomain(fallbackUrl);
}

function decodeHtmlEntities(str) {
  return String(str || '')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/&#(\d+);/g, (_, n) => {
      const code = Number(n);
      return Number.isFinite(code) && code > 0 && code < 0x110000 ? String.fromCodePoint(code) : ' ';
    });
}

/**
 * Lightweight HTML-to-Markdown + link extractor for zero-Browser-Run HTTP fallback.
 */
export function htmlToMarkdownAndLinks(html, baseUrl = '') {
  const raw = String(html || '');
  const titleMatch = raw.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  const title = titleMatch ? decodeHtmlEntities(titleMatch[1]).replace(/\s+/g, ' ').trim().slice(0, 120) : '';

  const links = [];
  const anchorRe = /<a\b[^>]*href=["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi;
  let am;
  while ((am = anchorRe.exec(raw)) !== null && links.length < 120) {
    const href = decodeHtmlEntities(am[1]).trim();
    const label = decodeHtmlEntities(am[2].replace(/<[^>]+>/g, ' ')).replace(/\s+/g, ' ').trim();
    if (href) links.push({ href, text: label });
  }

  const cleaned = raw
    .replace(/<(?:script|style|noscript|svg|iframe|header|footer|nav)[^>]*>[\s\S]*?<\/(?:script|style|noscript|svg|iframe|header|footer|nav)>/gi, '\n')
    .replace(/<!--[\s\S]*?-->/g, ' ')
    .replace(/<h1[^>]*>([\s\S]*?)<\/h1>/gi, '\n# $1\n')
    .replace(/<h2[^>]*>([\s\S]*?)<\/h2>/gi, '\n## $1\n')
    .replace(/<h3[^>]*>([\s\S]*?)<\/h3>/gi, '\n### $1\n')
    .replace(/<li[^>]*>([\s\S]*?)<\/li>/gi, '\n- $1')
    .replace(/<(?:p|div|tr|br|section|article)[^>]*>/gi, '\n')
    .replace(/<[^>]+>/g, ' ');

  const markdown = truncateMarkdown(
    decodeHtmlEntities(cleaned)
      .replace(/[ \t]+/g, ' ')
      .replace(/\n[ \t]+/g, '\n')
      .replace(/\n{3,}/g, '\n\n')
      .trim(),
    MAX_MARKDOWN_CHARS,
  );

  return {
    title: title || inferTitleFromMarkdown(markdown, baseUrl),
    markdown,
    links: filterRelevantLinks(links, baseUrl, MAX_LINKS),
  };
}

/**
 * Truncates markdown cleanly at a line/word boundary within maxChars.
 */
export function truncateMarkdown(rawMarkdown, maxChars = MAX_MARKDOWN_CHARS) {
  const cleaned = String(rawMarkdown || '')
    .replace(/\r\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
  if (cleaned.length <= maxChars) return cleaned;
  const slice = cleaned.slice(0, maxChars);
  const lastNewline = slice.lastIndexOf('\n');
  const cut = lastNewline > maxChars * 0.7 ? lastNewline : maxChars;
  return `${slice.slice(0, cut).trim()}\n\n[…truncated]`;
}

/**
 * Normalizes, deduplicates, filters, and ranks extracted links from Cloudflare `/snapshot` or HTML.
 */
export function filterRelevantLinks(rawLinks, baseUrl = '', maxLinks = MAX_LINKS) {
  if (!Array.isArray(rawLinks) || rawLinks.length === 0) return [];
  const baseHost = extractDomain(baseUrl).toLowerCase();
  const seen = new Set();
  const scored = [];

  for (const item of rawLinks) {
    const rawHref = typeof item === 'string'
      ? item
      : (item?.href || item?.url || '');
    const rawText = typeof item === 'object' && item
      ? String(item.text || item.title || '').replace(/\s+/g, ' ').trim()
      : '';
    if (!rawHref) continue;

    let absUrl;
    try {
      absUrl = baseUrl ? new URL(String(rawHref).trim(), baseUrl).toString() : new URL(String(rawHref).trim()).toString();
    } catch {
      continue;
    }
    if (!isSafePublicHttpUrl(absUrl)) continue;
    if (NON_CONTENT_EXT_RE.test(absUrl)) continue;
    if (LOW_VALUE_HOST_RE.test(absUrl)) continue;

    const canonical = absUrl.split('#')[0];
    if (seen.has(canonical)) continue;
    seen.add(canonical);

    const host = extractDomain(canonical).toLowerCase();
    const title = rawText.slice(0, 100) || host;
    let score = 0;
    if (rawText.length >= 6 && rawText.length <= 120) score += 3;
    if (baseHost && host === baseHost) score += 1;
    if (/\/(p|dp|product|products|item|article|news|wiki|compare|specs|reviews)\b/i.test(canonical)) score += 3;
    if (/\/(login|signin|signup|register|privacy|terms|cookies|help|careers|about|cart|checkout)\b/i.test(canonical)) score -= 4;
    if (canonical.length > 260) score -= 2;

    scored.push({ title, url: canonical, score });
  }

  return scored
    .sort((a, b) => b.score - a.score)
    .slice(0, maxLinks)
    .map(({ title, url }) => ({ title, url }));
}

/**
 * Detects bot-blocks, CAPTCHAs, Cloudflare challenges, login walls, or checkout screens.
 */
export function detectBlockedOrLoginPage({ url = '', title = '', markdown = '', httpStatus = 200 } = {}) {
  if (httpStatus === 403 || httpStatus === 429) {
    return {
      needs_user_browser: true,
      reason: httpStatus === 429
        ? 'This site rate-limited automated browsing. Open it in your browser to continue.'
        : 'This site blocked automated browsing (verification or login required).',
    };
  }
  const lowerUrl = String(url || '').toLowerCase();
  if (BLOCKED_URL_RE.test(lowerUrl)) {
    return {
      needs_user_browser: true,
      reason: 'Verification, login, or checkout page detected — open it directly in your browser.',
    };
  }
  const sample = `${title}\n${String(markdown || '').slice(0, 2200)}`;
  const isShortChallengePage = String(markdown || '').trim().length < 1800;
  if (CHALLENGE_OR_LOGIN_RE.test(sample) && (isShortChallengePage || /\b(captcha|recaptcha|hcaptcha|turnstile|verify you are human|sign in to continue|log in to continue|enter (?:your )?otp|access denied|attention required)\b/i.test(sample))) {
    return {
      needs_user_browser: true,
      reason: 'This page requires a login, CAPTCHA, or human check. Open it in your browser to continue.',
    };
  }
  return { needs_user_browser: false, reason: null };
}

function mergeSignalWithTimeout(externalSignal, timeoutMs) {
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

/**
 * Fast server-side HTTP fetch + HTML-to-Markdown fallback used when Cloudflare Free Tier
 * `1 req / 10s` pacing window hasn't elapsed or when Browser Run returns HTTP 429.
 */
export async function fetchHttpPageMarkdown(
  targetUrl,
  { fetchImpl = fetch, timeoutMs = HTTP_FALLBACK_TIMEOUT_MS, signal = null } = {},
) {
  if (signal?.aborted) {
    return { ok: false, aborted: true, needs_user_browser: false, status: 499, error: 'Aborted', url: String(targetUrl || ''), title: '', screenshot_base64: '', markdown: '', links: [], source: 'http_fallback' };
  }
  const cleanUrl = String(targetUrl || '').trim();
  if (!isSafePublicHttpUrl(cleanUrl)) {
    return {
      ok: false,
      needs_user_browser: false,
      status: 400,
      error: 'Desk can only browse public HTTP or HTTPS web pages.',
      url: cleanUrl,
      title: '',
      screenshot_base64: '',
      markdown: '',
      links: [],
      source: 'http_fallback',
    };
  }
  try {
    const resp = await fetchImpl(cleanUrl, {
      method: 'GET',
      redirect: 'follow',
      headers: {
        'User-Agent': 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36',
        Accept: 'text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5',
        'Accept-Language': 'en-US,en;q=0.9',
      },
      signal: mergeSignalWithTimeout(signal, timeoutMs),
    });
    const finalUrl = resp.url || cleanUrl;
    if (resp.status === 403 || resp.status === 429) {
      const check = detectBlockedOrLoginPage({ url: finalUrl, httpStatus: resp.status });
      return {
        ok: false,
        needs_user_browser: check.needs_user_browser,
        reason: check.reason,
        error: check.reason,
        fallback_url: finalUrl,
        url: finalUrl,
        title: extractDomain(finalUrl),
        screenshot_base64: '',
        markdown: '',
        links: [],
        status: resp.status,
        source: 'http_fallback',
      };
    }
    if (!resp.ok) {
      return {
        ok: false,
        needs_user_browser: false,
        status: resp.status,
        error: `Couldn't load ${extractDomain(finalUrl)} right now (HTTP ${resp.status}).`,
        fallback_url: finalUrl,
        url: finalUrl,
        title: extractDomain(finalUrl),
        screenshot_base64: '',
        markdown: '',
        links: [],
        source: 'http_fallback',
      };
    }
    const html = await resp.text();
    const { title, markdown, links } = htmlToMarkdownAndLinks(html, finalUrl);
    const blockCheck = detectBlockedOrLoginPage({ url: finalUrl, title, markdown, httpStatus: resp.status });
    if (blockCheck.needs_user_browser) {
      return {
        ok: false,
        needs_user_browser: true,
        reason: blockCheck.reason,
        fallback_url: finalUrl,
        url: finalUrl,
        title,
        screenshot_base64: '',
        markdown: '',
        links: [],
        status: resp.status,
        source: 'http_fallback',
      };
    }
    if (!markdown || markdown.length < 40) {
      return {
        ok: false,
        needs_user_browser: false,
        status: 502,
        error: `Couldn't extract readable text from ${extractDomain(finalUrl)}.`,
        fallback_url: finalUrl,
        url: finalUrl,
        title,
        screenshot_base64: '',
        markdown: '',
        links,
        source: 'http_fallback',
      };
    }
    return {
      ok: true,
      needs_user_browser: false,
      reason: null,
      fallback_url: null,
      url: finalUrl,
      title,
      screenshot_base64: '',
      markdown,
      links,
      status: resp.status,
      source: 'http_fallback',
    };
  } catch (err) {
    const isTimeout = err?.name === 'TimeoutError' || err?.name === 'AbortError';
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
      source: 'http_fallback',
    };
  }
}

/**
 * Parses Cloudflare `/browser-run/snapshot` JSON payload into normalized Desk snapshot structure.
 */
export function parseCloudflareSnapshotResponse(payload, fallbackUrl = '', httpStatus = 200) {
  const result = payload?.result && typeof payload.result === 'object' ? payload.result : (payload || {});
  const resolvedUrl = String(result.url || result.finalUrl || fallbackUrl || '').trim();
  const markdown = truncateMarkdown(result.markdown || result.content_markdown || '', MAX_MARKDOWN_CHARS);
  const rawTitle = String(result.title || result.metadata?.title || '').trim();
  const title = (rawTitle || inferTitleFromMarkdown(markdown, resolvedUrl)).slice(0, 120);
  const links = filterRelevantLinks(result.links, resolvedUrl, MAX_LINKS);

  let screenshotBase64 = stripDataUriPrefix(result.screenshot || '');
  if (screenshotBase64.length > MAX_SCREENSHOT_BASE64_CHARS) {
    screenshotBase64 = '';
  }

  const blockCheck = detectBlockedOrLoginPage({
    url: resolvedUrl,
    title,
    markdown,
    httpStatus,
  });

  if (blockCheck.needs_user_browser) {
    return {
      ok: false,
      needs_user_browser: true,
      reason: blockCheck.reason,
      fallback_url: resolvedUrl || fallbackUrl,
      url: resolvedUrl || fallbackUrl,
      title,
      screenshot_base64: screenshotBase64,
      markdown: '',
      links: [],
      status: httpStatus,
      source: 'cloudflare',
    };
  }

  return {
    ok: true,
    needs_user_browser: false,
    reason: null,
    fallback_url: null,
    url: resolvedUrl || fallbackUrl,
    title,
    screenshot_base64: screenshotBase64,
    markdown,
    links,
    status: httpStatus,
    source: 'cloudflare',
  };
}

/**
 * Calls Cloudflare Browser Run unified `/snapshot` REST endpoint once to fetch
 * screenshot (JPEG base64), markdown, and links together.
 *
 * - Never hits search engine pages (html.duckduckgo.com / Google Search).
 * - Enforces Cloudflare Free Tier `1 req / 10.5s` pacing (`lastCfSnapshotAt`).
 * - Falls back automatically to fast server-side HTTP fetch + HTML-to-Markdown
 *   when inside the pacing cooldown OR on HTTP 429 rate-limit responses.
 */
export async function fetchCloudflareSnapshot(
  targetUrl,
  {
    env = process.env,
    fetchImpl = fetch,
    signal = null,
    httpFallbackImpl = (u) => fetchHttpPageMarkdown(u, { fetchImpl, signal }),
    timeoutMs = DEFAULT_SNAPSHOT_TIMEOUT_MS,
    nowFn = () => Date.now(),
    sleepFn = (ms) => new Promise((r) => setTimeout(r, ms)),
    preferHttpIfRateLimited = true,
    waitForSlot = false,
  } = {},
) {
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
    };
  }

  // Never send search-engine result pages to Cloudflare Browser Run (instant datacenter CAPTCHA).
  if (isSearchEngineUrl(cleanUrl)) {
    return {
      ok: false,
      needs_user_browser: false,
      redirect_to_search: true,
      search_query: extractSearchQueryFromUrl(cleanUrl),
      status: 422,
      error: 'Search pages should use the fast search API instead of Browser Run.',
      fallback_url: cleanUrl,
      url: cleanUrl,
      title: extractDomain(cleanUrl),
      screenshot_base64: '',
      markdown: '',
      links: [],
    };
  }

  const accountId = String(env.CLOUDFLARE_ACCOUNT_ID || '').trim();
  const apiToken = String(env.CLOUDFLARE_API_TOKEN || '').trim();
  if (!accountId || !apiToken) {
    if (preferHttpIfRateLimited) {
      const fb = await httpFallbackImpl(cleanUrl);
      if (fb?.ok) return fb;
    }
    return {
      ok: false,
      needs_user_browser: false,
      status: 503,
      error: 'Cloudflare Browser Run is not configured on the server yet.',
      fallback_url: cleanUrl,
      url: cleanUrl,
      title: extractDomain(cleanUrl),
      screenshot_base64: '',
      markdown: '',
      links: [],
    };
  }

  // Respect Cloudflare Free Tier 1 req / 10s limit.
  const now = nowFn();
  const elapsed = lastCfSnapshotAt > 0 ? now - lastCfSnapshotAt : CF_MIN_INTERVAL_MS;
  if (elapsed < CF_MIN_INTERVAL_MS) {
    const remainingMs = CF_MIN_INTERVAL_MS - elapsed;
    if (waitForSlot && remainingMs <= CF_MIN_INTERVAL_MS) {
      await sleepFn(remainingMs);
    } else if (preferHttpIfRateLimited) {
      console.log(`[cloudflareBrowser] pacing window (${remainingMs}ms left) — using HTTP fallback for ${extractDomain(cleanUrl)}`);
      return httpFallbackImpl(cleanUrl);
    }
  }

  lastCfSnapshotAt = nowFn();
  const endpoint = `https://api.cloudflare.com/client/v4/accounts/${encodeURIComponent(accountId)}/browser-run/snapshot`;
  const payload = {
    url: cleanUrl,
    formats: ['screenshot', 'markdown', 'links'],
    viewport: { width: 1080, height: 1440 },
    screenshotOptions: { type: 'jpeg', quality: 65, fullPage: false },
    gotoOptions: { waitUntil: 'domcontentloaded', timeout: 15000 },
  };

  try {
    const resp = await fetchImpl(endpoint, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${apiToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(payload),
      signal: mergeSignalWithTimeout(signal, timeoutMs),
    });

    const rawText = await resp.text().catch(() => '');
    let data = null;
    try {
      data = rawText ? JSON.parse(rawText) : null;
    } catch {
      data = null;
    }

    if (!resp.ok) {
      const cfErrorMsg = data?.errors?.[0]?.message || `HTTP ${resp.status}`;
      if (resp.status === 429) {
        console.warn('[cloudflareBrowser] HTTP 429 — falling back to HTTP fetch for', extractDomain(cleanUrl));
        if (preferHttpIfRateLimited) {
          const fb = await httpFallbackImpl(cleanUrl);
          if (fb?.ok || fb?.needs_user_browser) return fb;
        }
        return {
          ok: false,
          needs_user_browser: true,
          status: 429,
          reason: 'Browser Run is busy right now (rate limited). Open this page in your browser or retry shortly.',
          error: 'Browser Run is busy right now. Please try again in a moment.',
          fallback_url: cleanUrl,
          url: cleanUrl,
          title: extractDomain(cleanUrl),
          screenshot_base64: '',
          markdown: '',
          links: [],
        };
      }
      if (resp.status === 403) {
        const lower = String(cfErrorMsg).toLowerCase();
        const isAuthOrPerm = lower.includes('authentication') || lower.includes('unauthorized') || lower.includes('permission') || lower.includes('not authorized') || lower.includes('invalid');
        if (isAuthOrPerm) {
          console.error('[cloudflareBrowser] API auth/permission 403:', cfErrorMsg);
          if (preferHttpIfRateLimited) {
            const fb = await httpFallbackImpl(cleanUrl);
            if (fb?.ok) return fb;
          }
          return {
            ok: false,
            needs_user_browser: false,
            status: 403,
            error: 'Cloudflare Browser Run access was denied by the API token. Check Browser Run permissions.',
            fallback_url: cleanUrl,
            url: cleanUrl,
            title: extractDomain(cleanUrl),
            screenshot_base64: '',
            markdown: '',
            links: [],
          };
        }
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
        };
      }
      console.warn('[cloudflareBrowser] snapshot HTTP error:', resp.status, cfErrorMsg.slice(0, 180));
      if (preferHttpIfRateLimited && resp.status >= 500) {
        const fb = await httpFallbackImpl(cleanUrl);
        if (fb?.ok) return fb;
      }
      return {
        ok: false,
        needs_user_browser: false,
        status: resp.status,
        error: `Couldn't load ${extractDomain(cleanUrl)} right now (${cfErrorMsg.slice(0, 80)}).`,
        fallback_url: cleanUrl,
        url: cleanUrl,
        title: extractDomain(cleanUrl),
        screenshot_base64: '',
        markdown: '',
        links: [],
      };
    }

    if (data && data.success === false) {
      const cfMsg = data?.errors?.[0]?.message || 'Snapshot request failed';
      console.warn('[cloudflareBrowser] snapshot success=false:', cfMsg.slice(0, 180));
      const blocked = /\b(403|429|captcha|blocked|challenge|timeout|timed out)\b/i.test(cfMsg);
      if (/\b429|rate limit\b/i.test(cfMsg) && preferHttpIfRateLimited) {
        const fb = await httpFallbackImpl(cleanUrl);
        if (fb?.ok || fb?.needs_user_browser) return fb;
      }
      return {
        ok: false,
        needs_user_browser: blocked && !/timeout|timed out/i.test(cfMsg),
        status: 502,
        reason: blocked ? 'This page requires your browser (verification or block detected).' : null,
        error: `Couldn't open ${extractDomain(cleanUrl)}: ${cfMsg.slice(0, 90)}`,
        fallback_url: cleanUrl,
        url: cleanUrl,
        title: extractDomain(cleanUrl),
        screenshot_base64: '',
        markdown: '',
        links: [],
      };
    }

    return parseCloudflareSnapshotResponse(data, cleanUrl, resp.status);
  } catch (err) {
    const isTimeout = err?.name === 'TimeoutError' || err?.name === 'AbortError' || /timeout|aborted/i.test(String(err?.message || ''));
    console.warn('[cloudflareBrowser] snapshot exception:', isTimeout ? 'timeout' : (err?.message || err));
    if (preferHttpIfRateLimited) {
      const fb = await httpFallbackImpl(cleanUrl);
      if (fb?.ok) return fb;
    }
    return {
      ok: false,
      needs_user_browser: false,
      status: isTimeout ? 504 : 502,
      error: isTimeout
        ? `${extractDomain(cleanUrl)} took too long to load. Try again or open it in your browser.`
        : `Couldn't reach ${extractDomain(cleanUrl)} right now.`,
      fallback_url: cleanUrl,
      url: cleanUrl,
      title: extractDomain(cleanUrl),
      screenshot_base64: '',
      markdown: '',
      links: [],
    };
  }
}
