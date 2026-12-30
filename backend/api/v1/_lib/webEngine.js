/**
 * Mimore Internal Browser & Live Web-Info Engine (Backend)
 * - Three-lane intent classifier: LIVE_INFO | INTERNAL_BROWSER | OS_AGENT
 * - Zero-cost Open-Meteo weather (geocoding + forecast)
 * - Pluggable live web search: Gemini Google Search Grounding -> Tavily -> Brave -> DuckDuckGo fallback
 * - Compact browser DOM step planner for MimoreWebViewController
 *
 * Lives under _lib/ so Vercel Hobby stays within its 12-serverless-function limit.
 */

import { verifyClientAuth } from './auth.js';
import { extractBearerToken, getNeonSql, verifyNeonUser } from './neon.js';
import { evaluateUsageSnapshot, limitsForPlan, normalizeTimezone, toFlatUsageSummary } from './usagePolicy.js';

const WEATHER_WMO_MAP = {
  0: 'Clear sky',
  1: 'Mainly clear',
  2: 'Partly cloudy',
  3: 'Overcast',
  45: 'Foggy',
  48: 'Rime fog',
  51: 'Light drizzle',
  53: 'Moderate drizzle',
  55: 'Dense drizzle',
  61: 'Light rain',
  63: 'Moderate rain',
  65: 'Heavy rain',
  71: 'Light snow',
  73: 'Moderate snow',
  75: 'Heavy snow',
  80: 'Light rain showers',
  81: 'Moderate showers',
  82: 'Heavy showers',
  95: 'Thunderstorm',
  96: 'Thunderstorm with hail',
  99: 'Severe thunderstorm',
};

const NATIVE_APP_NAMES = [
  'whatsapp', 'youtube', 'yt music', 'blinkit', 'zepto', 'swiggy', 'zomato',
  'play store', 'playstore', 'instagram', 'telegram', 'spotify', 'netflix',
  'maps', 'google maps', 'gmail', 'settings', 'camera', 'clock', 'alarm',
  'timer', 'calendar', 'calculator', 'contacts', 'phone', 'dialer', 'messages',
  'sms', 'keep', 'notes', 'files', 'gallery', 'photos', 'uber', 'ola',
  'phonepe', 'paytm', 'gpay', 'google pay', 'amazon app', 'flipkart app',
];

const WEATHER_RE = /\b(weather|wheather|wether|weathr|waether|weater|temperature|temprature|temperture|tempurature|forecast|forcast|forecst|rain|raining|humidity|humdity|wind|aqi|air quality|hot outside|cold outside|umbrella)\b/i;

function normalizeQueryTypos(raw) {
  return String(raw || '')
    .replace(/\b(wheather|wether|weathr|waether|weater)\b/gi, 'weather')
    .replace(/\b(temprature|temperture|tempurature)\b/gi, 'temperature')
    .replace(/\b(forcast|forecst)\b/gi, 'forecast')
    .replace(/\bhumdity\b/gi, 'humidity');
}
const LIVE_INFO_RE = /\b(news|headline|headlines|score|scores|match score|live score|ipl|cricket|football|stock|share price|sensex|nifty|nasdaq|bitcoin|btc|eth|crypto|gold price|silver price|exchange rate|usd to inr|convert \d|who is|who was|what is|what's|when is|when did|where is|how tall|how old|how many|define |meaning of|latest |current |today'?s |breaking |right now)\b/i;
const BROWSER_RE = /\b(search (on |the )?web|google |duckduckgo|browse |open (the )?(website|site|url|link|page)|read (this |the )?(article|page|site|url|blog)|summarize (this |the )?(article|page|site|url)|compare .*prices online|fill (out )?(the |this )?(web )?form|research online|look up on the web)\b/i;
const URL_RE = /(https?:\/\/[^\s]+|(?:www\.)?[a-z0-9-]+\.(?:com|org|net|io|ai|in|co\.in|gov|edu|dev)(?:\/[^\s]*)?)/i;
const NATIVE_ACTION_RE = /\b(send (a )?(message|msg|text|whatsapp)|call |dial |ring |add .* to cart|order .* (on|from) |install |uninstall |download app|turn (on|off) (wifi|bluetooth|flashlight|hotspot|dnd|airplane)|set (an )?(alarm|timer)|take (a )?(photo|selfie|screenshot)|open my |launch )\b/i;

const WEATHER_FILLER_RE = /\b(check|show|tell|give|get|find|what|what's|whats|is|are|the|my|our|current|currently|local|outside|here|today|tomorrow|tonight|right|now|this|week|please|how|can|you|me|for|in|at|of|about|weather|wheather|wether|weathr|waether|weater|temperature|temprature|forecast|forcast|rain|aqi|humidity)\b/gi;

function extractCityFromWeatherQuery(goal) {
  const cleaned = normalizeQueryTypos(String(goal || '')).replace(/[?!.,]+$/g, '').trim();
  const patterns = [
    /\b(?:weather|temperature|forecast|rain|aqi|air quality)\s+(?:in|at|for|of)\s+([a-zA-Z\s.'-]{2,40})/i,
    /\b(?:in|at|for)\s+([a-zA-Z\s.'-]{2,40})\s+(?:weather|temperature|forecast|rain|today|tomorrow)/i,
    /^([a-zA-Z\s.'-]{2,30})\s+(?:weather|temperature|forecast)\b/i,
  ];
  for (const re of patterns) {
    const m = cleaned.match(re);
    if (m && m[1]) {
      const candidate = m[1]
        .replace(WEATHER_FILLER_RE, ' ')
        .replace(/\s+/g, ' ')
        .trim();
      if (candidate.length >= 2) return candidate;
    }
  }
  return '';
}

function normalizeUrl(raw) {
  const trimmed = String(raw || '').trim().replace(/[).,;!?]+$/, '');
  if (!trimmed) return '';
  if (/^https?:\/\//i.test(trimmed)) return trimmed;
  return `https://${trimmed}`;
}

function safeDomain(url) {
  try {
    return new URL(url).hostname.replace(/^www\./i, '');
  } catch {
    return '';
  }
}

export function classifyExecutionLane(goal) {
  const text = normalizeQueryTypos(String(goal || '').trim());
  const lower = text.toLowerCase();
  const urlMatch = text.match(URL_RE);
  const extractedUrl = urlMatch ? normalizeUrl(urlMatch[1]) : '';
  const isWeather = WEATHER_RE.test(lower);
  const weatherCity = isWeather ? extractCityFromWeatherQuery(text) : '';
  const defaultSearchUrl = `https://duckduckgo.com/?q=${encodeURIComponent(text)}`;

  if (!text) {
    return { lane: 'OS_AGENT', reason: 'empty_goal', isWeather: false, weatherCity: '', extractedUrl: '', searchUrl: '' };
  }

  // Strong explicit OS native control signals always stay on Accessibility / Tier 0.
  const mentionsNativeApp = NATIVE_APP_NAMES.some((app) => lower.includes(app));
  if (NATIVE_ACTION_RE.test(lower) || (mentionsNativeApp && !BROWSER_RE.test(lower) && !extractedUrl)) {
    // Edge case: "play X on youtube" or "open whatsapp" -> OS_AGENT
    return { lane: 'OS_AGENT', reason: 'native_app_action', isWeather: false, weatherCity: '', extractedUrl: '', searchUrl: defaultSearchUrl };
  }

  // Explicit URL or explicit web browser / multi-page web task -> INTERNAL_BROWSER.
  if (extractedUrl || BROWSER_RE.test(lower)) {
    return {
      lane: 'INTERNAL_BROWSER',
      reason: extractedUrl ? 'explicit_url' : 'explicit_browser_intent',
      isWeather,
      weatherCity,
      extractedUrl: extractedUrl || defaultSearchUrl,
      searchUrl: extractedUrl || defaultSearchUrl,
    };
  }

  // Weather, news, scores, prices, conversions, quick facts -> LIVE_INFO.
  if (isWeather || LIVE_INFO_RE.test(lower)) {
    return {
      lane: 'LIVE_INFO',
      reason: isWeather ? 'weather_query' : 'live_info_query',
      isWeather,
      weatherCity,
      extractedUrl: '',
      searchUrl: defaultSearchUrl,
    };
  }

  // Default fallback to native OS agent so nothing breaks existing automation.
  return { lane: 'OS_AGENT', reason: 'default_os_agent', isWeather: false, weatherCity: '', extractedUrl: '', searchUrl: defaultSearchUrl };
}

function extractFirstJsonObject(text) {
  if (!text || typeof text !== 'string') return null;
  let cleaned = text.trim();
  cleaned = cleaned.replace(/^```(?:json)?\s*/i, '').replace(/\s*```$/i, '').trim();
  const start = cleaned.indexOf('{');
  if (start === -1) return null;
  let depth = 0;
  let inString = false;
  let escape = false;
  for (let i = start; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (escape) {
      escape = false;
      continue;
    }
    if (ch === '\\' && inString) {
      escape = true;
      continue;
    }
    if (ch === '"') {
      inString = !inString;
      continue;
    }
    if (!inString) {
      if (ch === '{') depth++;
      else if (ch === '}') {
        depth--;
        if (depth === 0) {
          try {
            return JSON.parse(cleaned.slice(start, i + 1));
          } catch {
            return null;
          }
        }
      }
    }
  }
  return null;
}

async function fetchJsonWithTimeout(url, options = {}, timeoutMs = 6000, externalSignal = null) {
  const controller = new AbortController();
  const onExternalAbort = () => controller.abort(externalSignal?.reason);
  if (externalSignal) {
    if (externalSignal.aborted) {
      controller.abort(externalSignal.reason);
    } else {
      externalSignal.addEventListener('abort', onExternalAbort, { once: true });
    }
  }
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...options, signal: controller.signal });
    const text = await res.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      json = null;
    }
    return { ok: res.ok, status: res.status, json, text };
  } finally {
    clearTimeout(timer);
    if (externalSignal) {
      externalSignal.removeEventListener('abort', onExternalAbort);
    }
  }
}

function mergeTimeoutSignal(externalSignal, timeoutMs) {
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

async function resolveVercelOrIpGeo(req) {
  const headers = req?.headers || {};
  const latRaw = headers['x-vercel-ip-latitude'];
  const lonRaw = headers['x-vercel-ip-longitude'];
  const cityRaw = headers['x-vercel-ip-city'];
  const lat = Number(latRaw);
  const lon = Number(lonRaw);
  const city = cityRaw ? (() => {
    try { return decodeURIComponent(String(cityRaw)); } catch { return String(cityRaw); }
  })().trim() : '';

  if (Number.isFinite(lat) && Number.isFinite(lon)) {
    return { lat, lon, city, source: 'vercel_ip' };
  }
  if (city) {
    return { lat: NaN, lon: NaN, city, source: 'vercel_ip_city' };
  }

  try {
    const res = await fetchJsonWithTimeout('https://get.geojs.io/v1/ip/geo.json', {}, 3500);
    if (res.ok && res.json) {
      const gLat = Number(res.json.latitude);
      const gLon = Number(res.json.longitude);
      const gCity = String(res.json.city || '').trim();
      if (Number.isFinite(gLat) && Number.isFinite(gLon)) {
        return { lat: gLat, lon: gLon, city: gCity, source: 'geojs_ip' };
      }
    }
  } catch (err) {
    console.warn('[webEngine] IP geo fallback failed:', err?.message || err);
  }
  return null;
}

async function fetchOpenMeteoWeather({ lat, lon, city }) {
  let resolvedLat = Number(lat);
  let resolvedLon = Number(lon);
  let locationName = String(city || '').trim();

  if (!Number.isFinite(resolvedLat) || !Number.isFinite(resolvedLon)) {
    if (!locationName) {
      return { ok: false, needsCity: true, error: 'Missing location for weather lookup.' };
    }
    const queryCity = locationName;
    const geoUrl = `https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(queryCity)}&count=1&language=en&format=json`;
    const geo = await fetchJsonWithTimeout(geoUrl, {}, 5000);
    const hit = geo.json?.results?.[0];
    if (!hit) {
      return { ok: false, needsCity: !locationName, error: `Could not find location "${queryCity}".` };
    }
    resolvedLat = hit.latitude;
    resolvedLon = hit.longitude;
    const parts = [hit.name, hit.admin1, hit.country].filter(Boolean);
    const deduped = [];
    for (const part of parts) {
      if (!deduped.some((existing) => existing.toLowerCase() === String(part).toLowerCase())) {
        deduped.push(part);
      }
    }
    locationName = deduped.slice(0, 2).join(', ');
  } else if (!locationName) {
    locationName = 'Current location';
  }

  const forecastUrl =
    `https://api.open-meteo.com/v1/forecast?latitude=${encodeURIComponent(resolvedLat)}` +
    `&longitude=${encodeURIComponent(resolvedLon)}` +
    `&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m` +
    `&hourly=temperature_2m,precipitation_probability,weather_code` +
    `&forecast_days=1&timezone=auto`;

  const fx = await fetchJsonWithTimeout(forecastUrl, {}, 5500);
  if (!fx.ok || !fx.json?.current) {
    return { ok: false, error: 'Weather service unavailable right now.' };
  }

  const cur = fx.json.current;
  const tempC = Math.round(Number(cur.temperature_2m));
  const feelsLikeC = Math.round(Number(cur.apparent_temperature));
  const humidity = Math.round(Number(cur.relative_humidity_2m));
  const windKmh = Math.round(Number(cur.wind_speed_10m));
  const condition = WEATHER_WMO_MAP[Number(cur.weather_code)] || 'Variable conditions';

  const hourlyProbs = Array.isArray(fx.json.hourly?.precipitation_probability)
    ? fx.json.hourly.precipitation_probability.slice(0, 12).map((n) => Number(n) || 0)
    : [];
  const rainProb = hourlyProbs.length ? Math.max(...hourlyProbs) : 0;
  const hourlyTemps = Array.isArray(fx.json.hourly?.temperature_2m)
    ? fx.json.hourly.temperature_2m.slice(0, 12).map((n) => Math.round(Number(n) || 0))
    : [];
  const minT = hourlyTemps.length ? Math.min(...hourlyTemps) : tempC;
  const maxT = hourlyTemps.length ? Math.max(...hourlyTemps) : tempC;
  const hourlySummary = `Next 12h: ${minT}°–${maxT}°C · Rain up to ${rainProb}%`;

  const summary =
    `It's ${tempC}°C and ${condition.toLowerCase()} in ${locationName}, feeling like ${feelsLikeC}°C. ` +
    (rainProb >= 30 ? `There's up to a ${rainProb}% chance of rain today.` : `Humidity is ${humidity}% with ${windKmh} km/h winds.`);

  const searchUrl = `https://www.google.com/search?q=${encodeURIComponent(`weather ${locationName}`)}`;

  return {
    ok: true,
    body: {
      lane: 'LIVE_INFO',
      card_type: 'weather',
      provider_used: 'open-meteo',
      summary,
      weather: {
        temp_c: tempC,
        feels_like_c: feelsLikeC,
        condition,
        humidity,
        wind_kmh: windKmh,
        rain_prob: rainProb,
        hourly_summary: hourlySummary,
        location_name: locationName,
      },
      sources: [
        {
          title: `Open-Meteo Forecast · ${locationName}`,
          url: `https://open-meteo.com/`,
          domain: 'open-meteo.com',
        },
      ],
      can_open_in_browser: true,
      search_url: searchUrl,
    },
  };
}

const GROUNDING_REDIRECT_RE = /vertexaisearch\.cloud\.google\.com\/grounding-api-redirect\//i;
const INLINE_URL_RE = /https?:\/\/[^\s<>"'`)\]]+/gi;

function isGroundingRedirectUrl(url) {
  return GROUNDING_REDIRECT_RE.test(String(url || ''));
}

export function extractUrlsFromText(text) {
  const out = [];
  const raw = String(text || '');
  const matches = raw.match(INLINE_URL_RE) || [];
  for (const m of matches) {
    const cleaned = m.replace(/[.,;:!?)'"\]]+$/, '').trim();
    if (/^https?:\/\//i.test(cleaned) && !isGroundingRedirectUrl(cleaned)) {
      out.push(cleaned);
    }
  }
  return out;
}

export async function resolveGroundingRedirectUrl(rawUrl, { fetchImpl = fetch, timeoutMs = 2500 } = {}) {
  const clean = String(rawUrl || '').trim();
  if (!isGroundingRedirectUrl(clean)) return clean;
  try {
    const headResp = await fetchImpl(clean, {
      method: 'HEAD',
      redirect: 'manual',
      signal: AbortSignal.timeout(timeoutMs),
    });
    const loc = headResp.headers?.get?.('location');
    if (loc && /^https?:\/\//i.test(loc) && !isGroundingRedirectUrl(loc)) {
      return loc;
    }
    const getResp = await fetchImpl(clean, {
      method: 'GET',
      redirect: 'follow',
      signal: AbortSignal.timeout(timeoutMs),
    });
    const finalUrl = String(getResp.url || '').trim();
    try { getResp.body?.cancel?.(); } catch {}
    if (finalUrl && /^https?:\/\//i.test(finalUrl) && !isGroundingRedirectUrl(finalUrl)) {
      return finalUrl;
    }
  } catch {
    // Keep original redirect URI cleanly so Steel.dev / fetch can follow it.
  }
  return clean;
}

export async function searchWithGeminiGrounding(
  query,
  env = process.env,
  { maxSources = 5, concise = true, timeoutMs = 9500, fetchImpl = fetch, resolveRedirects = true, signal = null } = {},
) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey || signal?.aborted) return null;

  // Prefer live Gemini Search Grounding models available on this account:
  // gemini-3.5-flash-lite & gemini-3.8-flash (2.5/2.0 return 404 for new keys as of Dec 2026).
  // Do NOT set responseSchema or responseMimeType: 'application/json' — keeps groundingMetadata intact.
  const models = [
    String(env.GEMINI_GROUNDING_MODEL || '').trim(),
    String(env.GEMINI_MODEL || '').trim(),
    'gemini-3.5-flash-lite',
    'gemini-3.8-flash',
    String(env.GEMINI_VISION_MODEL || '').trim(),
    'gemini-2.5-flash',
  ].filter(Boolean);

  const instruction = concise
    ? `Search the web and answer concisely in 1 to 3 short factual sentences suitable for voice readout. Include exact numbers/dates if relevant. No markdown bullets.\nQuestion: ${query}`
    : `Search the web thoroughly for this query. Return concise factual findings (exact prices, numbers, dates, names) and include direct https:// source URLs for the best pages found.\nQuery: ${query}`;

  for (const model of [...new Set(models)]) {
    if (signal?.aborted) return null;
    const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(apiKey)}`;
    try {
      const resp = await fetchImpl(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        signal: mergeTimeoutSignal(signal, timeoutMs),
        body: JSON.stringify({
          contents: [
            {
              role: 'user',
              parts: [{ text: instruction }],
            },
          ],
          tools: [{ google_search: {} }],
          generationConfig: {
            maxOutputTokens: concise ? 320 : 850,
            temperature: 0.2,
          },
        }),
      });
      const rawText = await resp.text().catch(() => '');
      let json = null;
      try { json = rawText ? JSON.parse(rawText) : null; } catch { json = null; }
      if (!resp.ok) {
        console.warn(`[webEngine] Gemini grounding (${model}) HTTP ${resp.status}:`, rawText.slice(0, 180));
        continue;
      }

      const candidate = json?.candidates?.[0];
      // Filter out `thought: true` parts before extracting summary & inline URLs.
      const parts = Array.isArray(candidate?.content?.parts) ? candidate.content.parts : [];
      const summary = parts
        .filter((p) => !p?.thought && typeof p?.text === 'string')
        .map((p) => p.text)
        .join('\n')
        .trim();

      const rawChunks = Array.isArray(candidate?.groundingMetadata?.groundingChunks)
        ? candidate.groundingMetadata.groundingChunks
        : [];
      const seen = new Set();
      const rawSources = [];

      // 1. Grounding metadata web chunks
      for (const chunk of rawChunks) {
        const uri = String(chunk?.web?.uri || '').trim();
        const title = String(chunk?.web?.title || '').trim();
        if (!uri || !/^https?:\/\//i.test(uri) || seen.has(uri)) continue;
        seen.add(uri);
        rawSources.push({ uri, title });
        if (rawSources.length >= maxSources) break;
      }

      // 2. Direct https:// URLs emitted inside grounded text response
      if (rawSources.length < maxSources && summary) {
        for (const inlineUrl of extractUrlsFromText(summary)) {
          if (seen.has(inlineUrl)) continue;
          seen.add(inlineUrl);
          rawSources.push({ uri: inlineUrl, title: safeDomain(inlineUrl) });
          if (rawSources.length >= maxSources) break;
        }
      }

      if (!summary && rawSources.length === 0) continue;

      // Resolve Vertex AI grounding redirect URLs cleanly in parallel (bounded 2.5s timeout each).
      const resolvedList = await Promise.all(
        rawSources.map(async ({ uri, title }) => {
          const finalUrl = resolveRedirects && isGroundingRedirectUrl(uri)
            ? await resolveGroundingRedirectUrl(uri, { fetchImpl })
            : uri;
          return {
            title: String(title || safeDomain(finalUrl) || 'Source').slice(0, 80),
            url: finalUrl,
            domain: safeDomain(finalUrl),
          };
        }),
      );

      const dedupedSources = [];
      const finalSeen = new Set();
      for (const s of resolvedList) {
        const key = s.url.split('#')[0].toLowerCase();
        if (finalSeen.has(key)) continue;
        finalSeen.add(key);
        dedupedSources.push(s);
      }

      return {
        provider: `gemini_grounding:${model}`,
        summary,
        sources: dedupedSources,
      };
    } catch (err) {
      console.warn(`[webEngine] Gemini grounding (${model}) err:`, err?.message || err);
    }
  }
  return null;
}

async function searchWithTavily(query, env, { maxSources = 5, timeoutMs = 8000, signal = null } = {}) {
  const apiKey = String(env.TAVILY_API_KEY || '').trim();
  if (!apiKey || signal?.aborted) return null;
  const maxResults = Math.max(1, Math.min(10, Number(maxSources) || 5));
  try {
    const res = await fetchJsonWithTimeout(
      'https://api.tavily.com/search',
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          api_key: apiKey,
          query,
          search_depth: 'basic',
          include_answer: true,
          max_results: maxResults,
        }),
      },
      timeoutMs,
      signal,
    );
    if (!res.ok || !res.json) {
      console.warn(`[webEngine] Tavily HTTP ${res.status}:`, (res.text || '').slice(0, 160));
      return null;
    }
    const sources = (res.json.results || []).slice(0, maxResults).map((r) => ({
      title: String(r.title || safeDomain(r.url)).slice(0, 80),
      url: r.url,
      domain: safeDomain(r.url),
      snippet: String(r.content || '').slice(0, 360),
    })).filter((s) => s.url);
    return {
      provider: 'tavily',
      summary: String(res.json.answer || '').trim(),
      sources,
    };
  } catch (err) {
    console.warn('[webEngine] Tavily err:', err?.message || err);
    return null;
  }
}

async function searchWithBrave(query, env, { signal = null } = {}) {
  const apiKey = String(env.BRAVE_API_KEY || '').trim();
  if (!apiKey || signal?.aborted) return null;
  try {
    const url = `https://api.search.brave.com/res/v1/web/search?q=${encodeURIComponent(query)}&count=5`;
    const res = await fetchJsonWithTimeout(
      url,
      { headers: { Accept: 'application/json', 'X-Subscription-Token': apiKey } },
      6000,
      signal,
    );
    if (!res.ok || !res.json) return null;
    const sources = (res.json.web?.results || []).slice(0, 5).map((r) => ({
      title: String(r.title || safeDomain(r.url)).slice(0, 80),
      url: r.url,
      domain: safeDomain(r.url),
      snippet: String(r.description || '').slice(0, 280),
    })).filter((s) => s.url);
    return {
      provider: 'brave',
      summary: '',
      sources,
    };
  } catch {
    return null;
  }
}

function stripTags(html) {
  return String(html || '')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/\s+/g, ' ')
    .trim();
}

async function searchWithDuckDuckGo(query) {
  // 1. Instant Answer API (fast JSON)
  try {
    const ia = await fetchJsonWithTimeout(
      `https://api.duckduckgo.com/?q=${encodeURIComponent(query)}&format=json&no_html=1&skip_disambig=1`,
      {},
      4500,
    );
    const abstract = String(ia.json?.AbstractText || '').trim();
    const abstractUrl = String(ia.json?.AbstractURL || '').trim();
    const sources = [];
    if (abstractUrl && /^https?:\/\//i.test(abstractUrl)) {
      sources.push({
        title: String(ia.json?.Heading || safeDomain(abstractUrl)).slice(0, 80),
        url: abstractUrl,
        domain: safeDomain(abstractUrl),
        snippet: abstract.slice(0, 280),
      });
    }
    if (abstract && sources.length > 0) {
      return { provider: 'duckduckgo_ia', summary: abstract, sources };
    }
  } catch {
    // Fall through to HTML scrape.
  }

  // 2. Lightweight DDG HTML fallback (zero API key)
  try {
    const htmlRes = await fetchJsonWithTimeout(
      `https://html.duckduckgo.com/html/?q=${encodeURIComponent(query)}`,
      {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36',
        },
      },
      5500,
    );
    const html = htmlRes.text || '';
    const linkRe = /<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/gi;
    const snipRe = /<a[^>]+class="result__snippet"[^>]*>([\s\S]*?)<\/a>|<div[^>]+class="result__snippet"[^>]*>([\s\S]*?)<\/div>/gi;
    const links = [];
    let lm;
    while ((lm = linkRe.exec(html)) && links.length < 5) {
      let href = lm[1].replace(/&amp;/g, '&');
      const uddgMatch = href.match(/[?&]uddg=([^&]+)/);
      if (uddgMatch) href = decodeURIComponent(uddgMatch[1]);
      if (/^https?:\/\//i.test(href)) {
        links.push({ url: href, title: stripTags(lm[2]).slice(0, 80), domain: safeDomain(href), snippet: '' });
      }
    }
    let idx = 0;
    let sm;
    while ((sm = snipRe.exec(html)) && idx < links.length) {
      links[idx].snippet = stripTags(sm[1] || sm[2]).slice(0, 280);
      idx++;
    }
    if (links.length > 0) {
      return { provider: 'duckduckgo_html', summary: '', sources: links };
    }
  } catch {
    // Exhausted.
  }
  return null;
}

async function searchWithWikipedia(query) {
  try {
    const sRes = await fetchJsonWithTimeout(
      `https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=${encodeURIComponent(query)}&format=json&srlimit=3`,
      { headers: { 'User-Agent': 'MimoreApp/1.0' } },
      4500,
    );
    const hits = sRes.json?.query?.search || [];
    if (!hits.length) return null;
    const sources = hits.map((h) => ({
      title: String(h.title || '').slice(0, 80),
      url: `https://en.wikipedia.org/wiki/${encodeURIComponent(String(h.title || '').replace(/\s+/g, '_'))}`,
      domain: 'en.wikipedia.org',
      snippet: stripTags(h.snippet || '').slice(0, 280),
    }));
    return { provider: 'wikipedia', summary: '', sources };
  } catch {
    return null;
  }
}

/**
 * Fast text-only web search API helper for Desk's Search Stage (zero Browser Run quota).
 * Avoids sending datacenter IPs to DuckDuckGo HTML / Google Search CAPTCHA pages.
 */
export async function runFastWebSearch(rawQuery, env = process.env, { maxSources = 5, concise = true, timeoutMs = 9500, signal = null } = {}) {
  const query = normalizeQueryTypos(String(rawQuery || '').trim());
  if (!query || signal?.aborted) return null;
  // Prefer Tavily first when configured (avoids Gemini grounding 429 quota latency on every search).
  return (
    (await searchWithTavily(query, env, { maxSources, timeoutMs, signal })) ||
    (signal?.aborted ? null : await searchWithBrave(query, env, { signal })) ||
    (signal?.aborted ? null : await searchWithGeminiGrounding(query, env, { maxSources, concise, timeoutMs, signal })) ||
    (signal?.aborted ? null : await searchWithDuckDuckGoIaOnly(query, { signal })) ||
    (signal?.aborted ? null : await searchWithWikipedia(query))
  );
}

/**
 * Primary grounded web search helper exported for Desk Deep Research and smoke tests.
 */
export async function searchWeb(query, env = process.env, opts = {}) {
  return runFastWebSearch(query, env, { maxSources: 8, concise: false, timeoutMs: 10000, ...opts });
}

async function searchWithDuckDuckGoIaOnly(query, { signal = null } = {}) {
  if (signal?.aborted) return null;
  try {
    const ia = await fetchJsonWithTimeout(
      `https://api.duckduckgo.com/?q=${encodeURIComponent(query)}&format=json&no_html=1&skip_disambig=1`,
      {},
      4000,
      signal,
    );
    const abstract = String(ia.json?.AbstractText || '').trim();
    const abstractUrl = String(ia.json?.AbstractURL || '').trim();
    const sources = [];
    if (abstractUrl && /^https?:\/\//i.test(abstractUrl)) {
      sources.push({
        title: String(ia.json?.Heading || safeDomain(abstractUrl)).slice(0, 80),
        url: abstractUrl,
        domain: safeDomain(abstractUrl),
        snippet: abstract.slice(0, 280),
      });
    }
    if (abstract && sources.length > 0) {
      return { provider: 'duckduckgo_ia', summary: abstract, sources };
    }
  } catch {
    // ignore
  }
  return null;
}

async function synthesizeAnswerWithGroq(query, sources, env) {
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  const context = sources
    .map((s, i) => `[${i + 1}] ${s.title} (${s.domain}): ${s.snippet || ''}`)
    .join('\n');
  if (!groqKey || !context.trim()) {
    return sources[0]?.snippet || `Here are the top web results for "${query}".`;
  }
  try {
    const res = await fetchJsonWithTimeout(
      'https://api.groq.com/openai/v1/chat/completions',
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${groqKey}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          model: 'openai/gpt-oss-20b',
          reasoning_effort: 'low',
          max_tokens: 260,
          temperature: 0.2,
          messages: [
            {
              role: 'system',
              content: 'Use the provided search snippets when relevant to answer in 1 to 3 crisp, neutral, TTS-friendly sentences. If the snippets do not directly answer a general factual question, answer directly and accurately from general knowledge without mentioning snippets. No markdown.',
            },
            {
              role: 'user',
              content: `Question: ${query}\n\nSnippets:\n${context}`,
            },
          ],
        }),
      },
      4500,
    );
    const content = res.json?.choices?.[0]?.message?.content?.trim();
    return content || sources[0]?.snippet || `Here are the top web results for "${query}".`;
  } catch {
    return sources[0]?.snippet || `Here are the top web results for "${query}".`;
  }
}

async function checkQuotaForWeb(req, res) {
  const hasBearer = Boolean(extractBearerToken(req));
  const enforceAuth = String(process.env.MIMORE_ENFORCE_AUTH || '').toLowerCase() === 'true';
  if (!hasBearer && !enforceAuth) return { ok: true, usageSummary: null };
  const auth = await verifyNeonUser(req);
  if (!auth.ok) {
    res.status(auth.status).json({ ok: false, error: auth.error });
    return { ok: false };
  }
  try {
    const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || req.body?.timezone);
    const sql = getNeonSql();
    const since = new Date(Date.now() - 32 * 24 * 60 * 60 * 1000).toISOString();
    const [profileRows, events] = await Promise.all([
      sql`SELECT plan FROM public.profiles WHERE id = ${auth.user.id}::uuid LIMIT 1`,
      sql`
        SELECT id, client_request_id, to_char(local_date, 'YYYY-MM-DD') AS local_date, timezone, status, steps_used, max_steps, started_at, finished_at
        FROM public.task_usage_events
        WHERE user_id = ${auth.user.id}::uuid AND started_at >= ${since}::timestamptz
        ORDER BY started_at DESC LIMIT 500
      `,
    ]);
    const plan = profileRows?.[0]?.plan === 'pro' ? 'pro' : 'free';
    const limits = limitsForPlan(plan);
    const usageSnapshot = evaluateUsageSnapshot({ events, nowMs: Date.now(), timeZone: tz, limits });
    const usageSummary = toFlatUsageSummary({
      uid: auth.user.firebaseUid || auth.user.id,
      serverUserId: auth.user.id,
      snapshot: usageSnapshot,
    });
    return { ok: true, usageSummary };
  } catch {
    return { ok: true, usageSummary: null };
  }
}

export async function handleIntentRoute(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const goal = String(req.body?.goal || '').trim();
  if (!goal) return res.status(400).json({ error: 'Missing required field: goal' });
  return res.status(200).json({ ok: true, ...classifyExecutionLane(goal) });
}

export async function handleWebAnswer(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const body = req.body || {};
  const query = String(body.query || body.goal || '').trim();
  if (!query) return res.status(400).json({ error: 'Missing required field: query' });

  const quota = await checkQuotaForWeb(req, res);
  if (!quota.ok) return;

  const route = classifyExecutionLane(query);
  const env = process.env;

  // 1. Weather fast-path (Open-Meteo, zero key + Vercel/IP geo fallback)
  if (route.isWeather || body.forceWeather) {
    let lat = body.lat;
    let lon = body.lon;
    let city = String(body.city || route.weatherCity || '').trim();
    if ((!Number.isFinite(Number(lat)) || !Number.isFinite(Number(lon))) && !city) {
      const ipGeo = await resolveVercelOrIpGeo(req);
      if (ipGeo) {
        lat = ipGeo.lat;
        lon = ipGeo.lon;
        city = ipGeo.city || city;
        console.log('[webEngine] weather resolved via IP geo:', ipGeo.source, city || `${lat},${lon}`);
      }
    }
    let wx = await fetchOpenMeteoWeather({ lat, lon, city });
    // If an extracted city wasn't valid/found and we hadn't tried IP geo yet, fall back to Vercel/IP geo.
    if (!wx.ok && city && (!Number.isFinite(Number(lat)) || !Number.isFinite(Number(lon)))) {
      const ipGeo = await resolveVercelOrIpGeo(req);
      if (ipGeo) {
        wx = await fetchOpenMeteoWeather({ lat: ipGeo.lat, lon: ipGeo.lon, city: ipGeo.city });
      }
    }
    if (wx.ok) {
      return res.status(200).json({
        ...wx.body,
        billable: true,
        ...(quota.usageSummary ? { usage: quota.usageSummary } : {}),
      });
    }
    if (wx.needsCity) {
      return res.status(200).json({
        lane: 'LIVE_INFO',
        card_type: 'web_answer',
        provider_used: 'needs_city',
        billable: false,
        summary: 'Which city would you like the weather for?',
        sources: [],
        can_open_in_browser: true,
        search_url: `https://duckduckgo.com/?q=${encodeURIComponent(query)}`,
        ...(quota.usageSummary ? { usage: quota.usageSummary } : {}),
      });
    }
  }

  // 2. Live Web Search priority: Tavily -> Brave -> Gemini Grounding -> DuckDuckGo -> Wikipedia
  const normalizedQuery = normalizeQueryTypos(query);
  const searchResult =
    (await searchWithTavily(normalizedQuery, env, { maxSources: 5 })) ||
    (await searchWithBrave(normalizedQuery, env)) ||
    (await searchWithGeminiGrounding(normalizedQuery, env)) ||
    (await searchWithDuckDuckGo(normalizedQuery)) ||
    (await searchWithWikipedia(normalizedQuery));

  const searchUrl = `https://duckduckgo.com/?q=${encodeURIComponent(normalizedQuery)}`;

  if (!searchResult) {
    console.warn('[webEngine] all search providers missed for query:', normalizedQuery);
    return res.status(200).json({
      lane: 'LIVE_INFO',
      card_type: 'web_answer',
      provider_used: 'fallback_link',
      billable: false,
      summary: `I couldn't reach live search right now. Tap to open results for "${normalizedQuery}" in Mimore Browser.`,
      sources: [],
      can_open_in_browser: true,
      search_url: searchUrl,
      ...(quota.usageSummary ? { usage: quota.usageSummary } : {}),
    });
  }

  let summary = searchResult.summary;
  if (!summary && searchResult.sources.length > 0) {
    summary = await synthesizeAnswerWithGroq(normalizedQuery, searchResult.sources, env);
  }

  const cleanSources = searchResult.sources.map(({ title, url, domain }) => ({
    title,
    url,
    domain: domain || safeDomain(url),
  }));

  return res.status(200).json({
    lane: 'LIVE_INFO',
    card_type: 'web_answer',
    provider_used: searchResult.provider,
    billable: true,
    summary: summary || `Here are the latest results for "${normalizedQuery}".`,
    sources: cleanSources,
    can_open_in_browser: true,
    search_url: cleanSources[0]?.url || searchUrl,
    ...(quota.usageSummary ? { usage: quota.usageSummary } : {}),
  });
}

export async function handleWebStep(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const body = req.body || {};
  const goal = String(body.goal || '').trim();
  const domState = String(body.domState || '').trim();
  const recentActions = Array.isArray(body.recentActions) ? body.recentActions.slice(-6) : [];
  if (!goal || !domState) {
    return res.status(400).json({ error: 'Missing required fields: goal and domState' });
  }

  const systemPrompt = [
    'You drive an internal mobile WebView browser to achieve the user goal.',
    'Return ONLY a single JSON object matching this exact schema:',
    '{"thought":"<=12 words","action":"tap|type|scroll|navigate|back|extract_page|done","node_id":null,"text":"","url":"","direction":"down","submit":true,"final_answer":""}',
    'Rules:',
    '- Only tap or type on numbered #id interactive elements; never invent ids.',
    '- Use extract_page when a promising article/result page is open and you need more text.',
    '- Return done with a crisp 1-3 sentence final_answer as soon as you have the answer.',
  ].join('\n');

  const userPrompt = [
    `GOAL: ${goal}`,
    `STEP: ${body.step || 1}/${body.maxSteps || 10}`,
    recentActions.length ? `RECENT: ${recentActions.join(' | ')}` : '',
    `PAGE:\n${domState.slice(0, 6000)}`,
  ].filter(Boolean).join('\n\n');

  const env = process.env;
  const attempts = [];

  // 1. Groq fast models
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  if (groqKey) {
    for (const model of ['openai/gpt-oss-20b', 'openai/gpt-oss-120b']) {
      try {
        const resG = await fetchJsonWithTimeout(
          'https://api.groq.com/openai/v1/chat/completions',
          {
            method: 'POST',
            headers: {
              Authorization: `Bearer ${groqKey}`,
              'Content-Type': 'application/json',
            },
            body: JSON.stringify({
              model,
              reasoning_effort: 'low',
              max_tokens: 480,
              temperature: 0.1,
              response_format: { type: 'json_object' },
              messages: [
                { role: 'system', content: systemPrompt },
                { role: 'user', content: userPrompt },
              ],
            }),
          },
          5000,
        );
        const content = resG.json?.choices?.[0]?.message?.content;
        const parsed = extractFirstJsonObject(content);
        if (parsed && parsed.action) {
          return res.status(200).json({ ok: true, providerUsed: `groq:${model}`, action: parsed });
        }
        attempts.push(`${model}:invalid`);
      } catch (err) {
        attempts.push(`${model}:${err?.message || 'err'}`);
      }
    }
  }

  // 2. Gemini Flash-Lite fallback
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();
  if (geminiKey) {
    try {
      const model = String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim();
      const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(geminiKey)}`;
      const resGem = await fetchJsonWithTimeout(
        url,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            systemInstruction: { parts: [{ text: systemPrompt }] },
            contents: [{ role: 'user', parts: [{ text: userPrompt }] }],
            generationConfig: {
              maxOutputTokens: 320,
              temperature: 0.1,
              responseMimeType: 'application/json',
            },
          }),
        },
        6000,
      );
      const text = resGem.json?.candidates?.[0]?.content?.parts?.[0]?.text;
      const parsed = extractFirstJsonObject(text);
      if (parsed && parsed.action) {
        return res.status(200).json({ ok: true, providerUsed: `gemini:${model}`, action: parsed });
      }
      attempts.push('gemini:invalid');
    } catch (err) {
      attempts.push(`gemini:${err?.message || 'err'}`);
    }
  }

  return res.status(502).json({ ok: false, error: 'All browser step providers failed', attempts });
}
