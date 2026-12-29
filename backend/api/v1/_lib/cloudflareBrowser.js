/**
 * Server-side Cloudflare Browser Run `/snapshot` REST client.
 * Fetches screenshot (compressed JPEG base64), markdown, and extracted links in ONE API call.
 *
 * Uses existing Vercel environment variables:
 * - CLOUDFLARE_ACCOUNT_ID
 * - CLOUDFLARE_API_TOKEN
 */

const DEFAULT_SNAPSHOT_TIMEOUT_MS = 19000;
const MAX_MARKDOWN_CHARS = 12000;
const MAX_LINKS = 25;
const MAX_SCREENSHOT_BASE64_CHARS = 1600000;

const CHALLENGE_OR_LOGIN_RE = /\b(just a moment\.\.\.|checking your browser before accessing|cf-browser-verification|attention required!?\s*\|\s*cloudflare|captcha|recaptcha|hcaptcha|turnstile|verify you are human|are you a robot|sign in to continue|log in to continue|sign in to your account|enter (?:your )?otp|one[- ]time password|two[- ]factor|2fa verification|proceed to checkout|complete payment|place your order|pay now|card number|cvv|access denied|request blocked)\b/i;

const BLOCKED_URL_RE = /\/(checkout|payment|billing\/pay|challenge\/|captcha|cdn-cgi\/challenge)/i;

const NON_CONTENT_EXT_RE = /\.(?:png|jpe?g|gif|webp|svg|ico|css|js|mjs|woff2?|ttf|eot|mp4|webm|mp3|zip|gz|exe|apk)(?:[?#]|$)/i;

const LOW_VALUE_HOST_RE = /(?:^|\.)(?:doubleclick\.net|googlesyndication\.com|googleadservices\.com|googletagmanager\.com|facebook\.com\/sharer|twitter\.com\/intent|x\.com\/intent|pinterest\.com\/pin|addtoany\.com|mailto:)/i;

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
  // Block loopback, link-local, RFC1918, unspecified IPv4 & IPv6 literals.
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
 * Normalizes, deduplicates, filters, and ranks extracted links from Cloudflare `/snapshot`.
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

    // Strip fragment hash for dedupe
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
  };
}

/**
 * Calls Cloudflare Browser Run unified `/snapshot` REST endpoint once to fetch
 * screenshot (JPEG base64), markdown, and links together.
 *
 * Never throws on 403 / 429 / timeouts / config issues — returns structured results.
 */
export async function fetchCloudflareSnapshot(
  targetUrl,
  {
    env = process.env,
    fetchImpl = fetch,
    timeoutMs = DEFAULT_SNAPSHOT_TIMEOUT_MS,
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

  const accountId = String(env.CLOUDFLARE_ACCOUNT_ID || '').trim();
  const apiToken = String(env.CLOUDFLARE_API_TOKEN || '').trim();
  if (!accountId || !apiToken) {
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
      signal: AbortSignal.timeout(timeoutMs),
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
      // Cloudflare returning 403/429 can be either token permission / rate-limit OR target site block.
      if (resp.status === 429) {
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
