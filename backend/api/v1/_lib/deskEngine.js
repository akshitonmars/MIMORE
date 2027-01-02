/**
 * Desk Backend Engine
 * - Multi-turn chat-first browser & research agent (/desk/chat)
 * - Autonomous single-step action planner (/desk/act)
 * - Zero-token watch evaluation helper (/desk/evaluate-watch)
 * - Fair quota accounting: NEVER charges 4xx/5xx, intermediate steps, or unchanged watches;
 *   charges at most ONCE per completed run/turn idempotently.
 *
 * Lives under _lib/ so Vercel Hobby stays within its 12-serverless-function limit.
 */

import { verifyClientAuth } from './auth.js';
import {
  clearUserBrowserProfile,
  getUserBrowserProfile,
  getUserVm,
  loadDecryptedProfileData,
  touchUserBrowserProfileLastUsed,
  upsertUserBrowserProfile,
  upsertUserVm,
} from './browserProfiles.js';
import {
  captureE2BScreenshot,
  captureE2BSnapshot,
  createE2BDeskSession,
  highlightAndActE2B,
  pauseE2BSandbox,
  sendE2BCommands,
} from './browserProvider.js';
import {
  createApprovalRequest,
  createOrUpdateDeskJob,
  isDeskJobStopped,
  waitForApprovalDecision,
} from './deskJobs.js';
import { sendPushToUser } from './fcmPush.js';
import {
  extractDomain,
  extractSearchQueryFromUrl,
  fetchHttpPageMarkdown,
  isSafePublicHttpUrl,
  isSearchEngineUrl,
} from './cloudflareBrowser.js';
import {
  captureLiveSessionSnapshot,
  captureSteelSessionScreenshot,
  createSteelLiveSession,
  detectBotChallenge,
  fetchSteelScrape,
  highlightAndActInSession,
  isLiveSessionReleased,
  pauseLiveSession,
  pickInteractiveExploreTarget,
  releaseLiveSession,
  resumeLiveSession,
  sendSteelCommands,
  unregisterLiveSession,
  upsertPersistedSessionState,
  waitForChallengeTakeoverWindow,
  waitWhileSessionPaused,
} from './steelBrowser.js';
import { getNeonSql, verifyNeonUser } from './neon.js';
import { parseFirstJsonObject } from './providerRouter.js';
import { computeNextLocalMidnightMs, formatLocalDate, limitsForPlan, normalizeTimezone, ROLLING_HOUR_MS } from './usagePolicy.js';
import { runFastWebSearch } from './webEngine.js';

const VALID_DESK_ACTIONS = new Set([
  'click',
  'type',
  'scroll',
  'open_url',
  'compare',
  'pause_for_user',
  'done',
]);

const HUMAN_HANDOFF_RE = /\b(captcha|recaptcha|hcaptcha|verify you are human|are you a robot|sign in to continue|log in to continue|enter (?:your )?otp|one[- ]time password|two[- ]factor|2fa verification|proceed to checkout|complete payment|place your order|pay now|card number|cvv)\b/i;

export function detectHumanHandoff({ url = '', title = '', visibleText = '' } = {}) {
  const combined = `${title}\n${visibleText.slice(0, 1800)}`;
  if (HUMAN_HANDOFF_RE.test(combined)) {
    return 'Needs your tap — login, OTP, CAPTCHA, or checkout detected.';
  }
  const lowerUrl = String(url || '').toLowerCase();
  if (/\/(checkout|payment|billing\/pay|challenge\/|captcha)/.test(lowerUrl)) {
    return 'Needs your tap — checkout or verification screen.';
  }
  return null;
}

export function normalizeDeskAction(raw, { handoffReason = null, fallbackUrl = '' } = {}) {
  if (handoffReason) {
    return {
      action: 'pause_for_user',
      target_id: null,
      text: null,
      url: null,
      status_line: 'Paused — needs your tap',
      result_card: null,
      pause_reason: handoffReason,
    };
  }

  let action = String(raw?.action || '').trim().toLowerCase();
  if (action === 'tap') action = 'click';
  if (action === 'navigate') action = 'open_url';
  if (!VALID_DESK_ACTIONS.has(action)) action = 'done';

  const targetId = raw?.target_id != null && String(raw.target_id).trim()
    ? String(raw.target_id).trim()
    : (raw?.node_id != null ? `#${String(raw.node_id).replace(/^#/, '')}` : null);
  const text = raw?.text != null && String(raw.text).trim() ? String(raw.text).trim().slice(0, 400) : null;
  const rawUrl = raw?.url != null && String(raw.url).trim() ? String(raw.url).trim() : null;
  const safeUrl = rawUrl && /^https?:\/\//i.test(rawUrl) ? rawUrl : null;

  const statusLine = String(raw?.status_line || raw?.thought || defaultStatusForAction(action))
    .trim()
    .slice(0, 90) || defaultStatusForAction(action);

  let resultCard = null;
  if (raw?.result_card && typeof raw.result_card === 'object') {
    const rc = raw.result_card;
    const highlights = Array.isArray(rc.highlights)
      ? rc.highlights.map((h) => String(h || '').trim()).filter(Boolean).slice(0, 8)
      : [];
    const sources = Array.isArray(rc.sources)
      ? rc.sources
          .map((s) => ({
            title: String(s?.title || s?.domain || s?.url || '').trim().slice(0, 80),
            url: String(s?.url || '').trim(),
          }))
          .filter((s) => /^https?:\/\//i.test(s.url))
          .slice(0, 6)
      : [];
    if (sources.length === 0 && fallbackUrl && /^https?:\/\//i.test(fallbackUrl)) {
      sources.push({ title: safeHost(fallbackUrl), url: fallbackUrl });
    }
    const summary = String(rc.summary || '').trim().slice(0, 1800);
    const title = String(rc.title || '').trim().slice(0, 120);
    if (title || summary || highlights.length > 0) {
      resultCard = { title: title || 'Desk Summary', summary, highlights, sources };
    }
  }

  if (action === 'done' && !resultCard && text) {
    resultCard = {
      title: 'Desk Summary',
      summary: text,
      highlights: [],
      sources: fallbackUrl && /^https?:\/\//i.test(fallbackUrl) ? [{ title: safeHost(fallbackUrl), url: fallbackUrl }] : [],
    };
  }

  return {
    action,
    target_id: action === 'click' || action === 'type' ? targetId : null,
    text,
    url: action === 'open_url' ? safeUrl : null,
    status_line: statusLine,
    result_card: action === 'done' || action === 'compare' ? resultCard : null,
    pause_reason: action === 'pause_for_user'
      ? String(raw?.pause_reason || 'Needs your tap — login or CAPTCHA.').trim().slice(0, 160)
      : null,
  };
}

export function normalizeWatchEvaluation(raw) {
  return {
    triggered: Boolean(raw?.triggered),
    headline: String(raw?.headline || (raw?.triggered ? 'Update detected' : 'No matching change')).trim().slice(0, 100),
    summary: String(raw?.summary || '').trim().slice(0, 600),
  };
}

function defaultStatusForAction(action) {
  switch (action) {
    case 'click': return 'Opening link…';
    case 'type': return 'Typing query…';
    case 'scroll': return 'Scrolling page…';
    case 'open_url': return 'Navigating to page…';
    case 'compare': return 'Comparing open tabs…';
    case 'pause_for_user': return 'Paused — needs your tap';
    default: return 'Wrapping up summary…';
  }
}

function safeHost(url) {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return 'Source';
  }
}

function getFastDeskProviders(env = process.env) {
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();
  const out = [];
  if (groqKey) {
    out.push({
      id: 'groq_120b',
      kind: 'openai',
      url: 'https://api.groq.com/openai/v1/chat/completions',
      apiKey: groqKey,
      model: String(env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-120b').trim(),
      isGptOss: true,
      timeoutMs: 8500,
    });
    out.push({
      id: 'groq_20b',
      kind: 'openai',
      url: 'https://api.groq.com/openai/v1/chat/completions',
      apiKey: groqKey,
      model: String(env.GROQ_MODEL || 'openai/gpt-oss-20b').trim(),
      isGptOss: true,
      timeoutMs: 6500,
    });
  }
  if (geminiKey) {
    out.push({
      id: 'gemini_flash_lite',
      kind: 'gemini',
      apiKey: geminiKey,
      model: String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim(),
      timeoutMs: 8000,
    });
  }
  return out;
}

const ALLOWED_IMAGE_MIMES = new Set([
  'image/jpeg',
  'image/jpg',
  'image/png',
  'image/webp',
  'image/heic',
  'image/heif',
]);

export function sanitizeAttachedImages(rawImages) {
  if (!Array.isArray(rawImages)) return [];
  const out = [];
  for (const item of rawImages) {
    if (out.length >= 3) break;
    const rawB64 = String(item?.data_base64 || item?.base64 || '').trim();
    if (!rawB64) continue;
    const cleanB64 = rawB64.includes(',') ? rawB64.slice(rawB64.indexOf(',') + 1).trim() : rawB64;
    // Reject empty or oversized payloads (> ~2.5MB raw bytes) or non-base64 chars
    if (cleanB64.length < 32 || cleanB64.length > 3_500_000) continue;
    if (!/^[A-Za-z0-9+/=\s]+$/.test(cleanB64)) continue;
    const rawMime = String(item?.mime_type || item?.mimeType || 'image/jpeg').trim().toLowerCase();
    const mimeType = ALLOWED_IMAGE_MIMES.has(rawMime)
      ? (rawMime === 'image/jpg' ? 'image/jpeg' : rawMime)
      : 'image/jpeg';
    out.push({
      data_base64: cleanB64.replace(/\s+/g, ''),
      mime_type: mimeType,
      name: String(item?.name || `image_${out.length + 1}`).trim().slice(0, 80),
    });
  }
  return out;
}

function buildGeminiUserParts(textPrompt, images = []) {
  const parts = [];
  for (const img of images) {
    if (img?.data_base64 && img?.mime_type) {
      parts.push({
        inline_data: {
          mime_type: img.mime_type,
          data: img.data_base64,
        },
      });
    }
  }
  parts.push({ text: textPrompt });
  return parts;
}

function combineAbortSignals(externalSignal, timeoutMs) {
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

async function callDeskJsonLlm({ systemPrompt, userPrompt, images = [], maxTokens = 650, temperature = 0.15, signal = null, env = process.env, fetchImpl = fetch }) {
  const safeImages = sanitizeAttachedImages(images);
  const providers = getFastDeskProviders(env);
  // When images are attached, prioritize Gemini native multimodal vision models with deduplication.
  const ordered = safeImages.length > 0
    ? (() => {
        const geminiKey = String(env.GEMINI_API_KEY || '').trim();
        if (!geminiKey) return [];
        const modelCandidates = [...new Set([
          String(env.GEMINI_VISION_MODEL || '').trim(),
          String(env.GEMINI_MODEL || '').trim(),
          'gemini-3.5-flash-lite',
          'gemini-3.8-flash',
          'gemini-2.5-flash',
        ].filter(Boolean))];
        return modelCandidates.map((model) => ({
          id: `gemini_vision_${model}`,
          kind: 'gemini',
          apiKey: geminiKey,
          model,
          timeoutMs: 18000,
        }));
      })()
    : providers;
  if (ordered.length === 0) {
    throw new Error(safeImages.length > 0 ? 'Vision provider key not configured.' : 'No AI provider keys configured.');
  }
  const errors = [];
  for (const p of ordered) {
    if (signal?.aborted) throw new Error('Aborted');
    try {
      if (p.kind === 'openai') {
        const resp = await fetchImpl(p.url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${p.apiKey}`,
          },
          signal: combineAbortSignals(signal, p.timeoutMs),
          body: JSON.stringify({
            model: p.model,
            temperature,
            max_tokens: p.isGptOss ? Math.max(maxTokens, 900) : maxTokens,
            response_format: { type: 'json_object' },
            ...(p.isGptOss ? { reasoning_effort: 'low' } : {}),
            messages: [
              { role: 'system', content: systemPrompt },
              { role: 'user', content: userPrompt },
            ],
          }),
        });
        if (!resp.ok) {
          errors.push(`${p.id}: HTTP ${resp.status}`);
          continue;
        }
        const data = await resp.json();
        const text = data?.choices?.[0]?.message?.content;
        const parsed = parseFirstJsonObject(text);
        if (parsed) return { parsed, providerUsed: `${p.id} (${p.model})` };
        errors.push(`${p.id}: invalid JSON`);
      } else {
        const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(p.model)}:generateContent?key=${encodeURIComponent(p.apiKey)}`;
        const resp = await fetchImpl(url, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: combineAbortSignals(signal, safeImages.length > 0 ? Math.max(p.timeoutMs, 18000) : p.timeoutMs),
          body: JSON.stringify({
            system_instruction: { parts: [{ text: systemPrompt }] },
            contents: [{ role: 'user', parts: buildGeminiUserParts(userPrompt, safeImages) }],
            generationConfig: {
              temperature,
              maxOutputTokens: maxTokens,
              responseMimeType: 'application/json',
            },
          }),
        });
        if (!resp.ok) {
          errors.push(`${p.id}: HTTP ${resp.status}`);
          continue;
        }
        const data = await resp.json();
        const text = data?.candidates?.[0]?.content?.parts?.find((part) => part?.text && !part?.thought)?.text;
        const parsed = parseFirstJsonObject(text);
        if (parsed) return { parsed, providerUsed: `${p.id} (${p.model})` };
        errors.push(`${p.id}: invalid JSON`);
      }
    } catch (err) {
      errors.push(`${p.id}: ${err?.message || err}`);
    }
  }
  throw new Error(`Desk AI failed: ${errors.join(' | ')}`);
}

async function callDeskSynthesisLlm({ systemPrompt, userPrompt, images = [], maxTokens = 2400, temperature = 0.25, signal = null, env = process.env, fetchImpl = fetch }) {
  const safeImages = sanitizeAttachedImages(images);
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();
  const providers = [];
  // Prefer Gemini first for large multi-source synthesis and native vision understanding.
  if (geminiKey) {
    const geminiModels = [...new Set([
      String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim(),
      String(env.GEMINI_VISION_MODEL || 'gemini-3.8-flash').trim(),
      ...(safeImages.length > 0 ? ['gemini-2.5-flash'] : []),
    ].filter(Boolean))];
    for (const model of geminiModels) {
      providers.push({
        id: `gemini_${model}`,
        kind: 'gemini',
        apiKey: geminiKey,
        model,
        timeoutMs: 22000,
      });
    }
  }
  if (groqKey && safeImages.length === 0) {
    providers.push({
      id: 'groq_120b',
      kind: 'openai',
      url: 'https://api.groq.com/openai/v1/chat/completions',
      apiKey: groqKey,
      model: String(env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-120b').trim(),
      timeoutMs: 18000,
      compactPrompt: true,
    });
  }
  if (providers.length === 0) throw new Error('No AI provider keys configured.');

  const errors = [];
  for (const p of providers) {
    if (signal?.aborted) throw new Error('Aborted');
    try {
      const promptText = p.compactPrompt ? userPrompt.slice(0, 18000) : userPrompt;
      if (p.kind === 'gemini') {
        const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(p.model)}:generateContent?key=${encodeURIComponent(p.apiKey)}`;
        const resp = await fetchImpl(url, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: combineAbortSignals(signal, p.timeoutMs),
          body: JSON.stringify({
            system_instruction: { parts: [{ text: systemPrompt }] },
            contents: [{ role: 'user', parts: buildGeminiUserParts(promptText, safeImages) }],
            generationConfig: {
              temperature,
              maxOutputTokens: maxTokens,
            },
          }),
        });
        if (!resp.ok) {
          errors.push(`${p.id}: HTTP ${resp.status}`);
          continue;
        }
        const data = await resp.json();
        const text = data?.candidates?.[0]?.content?.parts?.filter((part) => !part?.thought).map((part) => part?.text || '').join('').trim();
        if (text) return { text, providerUsed: `${p.id} (${p.model})` };
        errors.push(`${p.id}: empty text`);
      } else {
        const resp = await fetchImpl(p.url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${p.apiKey}`,
          },
          signal: combineAbortSignals(signal, p.timeoutMs),
          body: JSON.stringify({
            model: p.model,
            temperature,
            max_tokens: maxTokens,
            reasoning_effort: 'low',
            messages: [
              { role: 'system', content: systemPrompt },
              { role: 'user', content: promptText },
            ],
          }),
        });
        if (!resp.ok) {
          errors.push(`${p.id}: HTTP ${resp.status}`);
          continue;
        }
        const data = await resp.json();
        const text = String(data?.choices?.[0]?.message?.content || '').trim();
        if (text) return { text, providerUsed: `${p.id} (${p.model})` };
        errors.push(`${p.id}: empty text`);
      }
    } catch (err) {
      errors.push(`${p.id}: ${err?.message || err}`);
    }
  }
  throw new Error(`Desk synthesis failed: ${errors.join(' | ')}`);
}

const DESK_ACT_SYSTEM_PROMPT = `You are Desk, an autonomous mobile browser & web research agent.
SAFETY BOUNDARY:
- You may read, scroll, search, extract, compare, and summarize web pages.
- NEVER submit payments, orders, checkouts, logins, OTPs, or public posts.
- If a page shows a CAPTCHA, login/OTP gate, payment/checkout, or irreversible form, return action="pause_for_user" with a clear pause_reason.

MULTI-TAB COMPARISON:
- If openTabsSummary is provided and the goal asks to compare tabs/products/pages, return action="compare" with a clean structured result_card comparing them side-by-side.

Return ONLY valid JSON matching this exact schema:
{
  "action": "click | type | scroll | open_url | compare | pause_for_user | done",
  "target_id": "#12",
  "text": null,
  "url": null,
  "status_line": "Short human status (e.g. 'Comparing battery specs')",
  "result_card": {
    "title": "Optional final title",
    "summary": "Concise summary / comparison",
    "highlights": ["Bullet 1", "Bullet 2"],
    "sources": [{"title": "...", "url": "..."}]
  },
  "pause_reason": null
}`;

const DESK_WATCH_SYSTEM_PROMPT = `You evaluate whether a monitored web page change satisfies a user's watch condition.
Return ONLY valid JSON:
{
  "triggered": true,
  "headline": "Short alert headline (<= 70 chars)",
  "summary": "1-2 concise sentences explaining what changed relative to the condition."
}`;

async function chargeCompletedDeskRunOnce(
  sql,
  userId,
  runId,
  goalPreview,
  timeZone,
  stepsUsed = 1,
  { isContinuation = false } = {},
) {
  const cleanRunId = String(runId || '').trim().slice(0, 80);
  if (!cleanRunId) return false;
  const reqId = `desk:${cleanRunId}`;
  const tz = normalizeTimezone(timeZone);
  const nowMs = Date.now();
  const localDate = formatLocalDate(nowMs, tz);
  const safeSteps = Math.max(1, Math.min(60, Number(stepsUsed) || 1));
  try {
    if (isContinuation) {
      const [updated] = await sql`
        UPDATE public.task_usage_events
        SET
          steps_used = LEAST(250, COALESCE(steps_used, 0) + ${safeSteps}),
          finished_at = now(),
          status = 'completed'
        WHERE user_id = ${userId}::uuid
          AND client_request_id = ${reqId}
        RETURNING id
      `;
      if (updated?.id) return false; // Continuation grouped under same Desk task; do not double-charge.
    }
    const [profile] = await sql`SELECT plan FROM public.profiles WHERE id = ${userId}::uuid LIMIT 1`;
    const limits = limitsForPlan(profile?.plan);
    const [inserted] = await sql`
      INSERT INTO public.task_usage_events (
        user_id, client_request_id, goal_preview, local_date, timezone, status, steps_used, max_steps, started_at, finished_at
      )
      SELECT
        ${userId}::uuid, ${reqId}, ${String(goalPreview || 'Desk run').slice(0, 120)},
        ${localDate}::date, ${tz}, 'completed', ${safeSteps}, ${limits.maxStepsPerTask}, now(), now()
      WHERE
        (SELECT COUNT(*)::int FROM public.task_usage_events
         WHERE user_id = ${userId}::uuid
           AND local_date = ${localDate}::date
           AND status NOT IN ('failed', 'cancelled')) < ${limits.dailyLimit}
        AND
        (SELECT COUNT(*)::int FROM public.task_usage_events
         WHERE user_id = ${userId}::uuid
           AND started_at > (now() - interval '60 minutes')
           AND status NOT IN ('failed', 'cancelled')) < ${limits.hourlyLimit}
      ON CONFLICT (client_request_id) DO NOTHING
      RETURNING id
    `;
    return Boolean(inserted?.id);
  } catch (err) {
    console.warn('[deskEngine] idempotent charge skipped:', err?.message || err);
    return false;
  }
}

export function resolveDeskChargeKey({ threadId = '', turnId = '', isContinuation = false } = {}) {
  const cleanThread = String(threadId ?? '').trim().replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 48);
  if (cleanThread && cleanThread !== '0') {
    return { runKey: `thread_${cleanThread}`, isContinuation: Boolean(isContinuation) };
  }
  const cleanTurn = String(turnId ?? '').trim().replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 64);
  if (cleanTurn) {
    return { runKey: `turn_${cleanTurn}`, isContinuation: false };
  }
  return { runKey: '', isContinuation: false };
}

async function checkQuotaForNewDeskRun(sql, userId, runId, timeZone) {
  const cleanRunId = String(runId || '').trim().slice(0, 80);
  const tz = normalizeTimezone(timeZone);
  const nowMs = Date.now();
  const localDate = formatLocalDate(nowMs, tz);
  const dailyResetAt = new Date(computeNextLocalMidnightMs(nowMs, tz)).toISOString();
  try {
    const [profile] = await sql`SELECT plan FROM public.profiles WHERE id = ${userId}::uuid LIMIT 1`;
    const limits = limitsForPlan(profile?.plan);
    if (cleanRunId) {
      const [existing] = await sql`
        SELECT id FROM public.task_usage_events
        WHERE user_id = ${userId}::uuid AND client_request_id = ${`desk:${cleanRunId}`}
        LIMIT 1
      `;
      if (existing) return { allowed: true, limits };
    }
    const [dailyRow] = await sql`
      SELECT COUNT(*)::int AS used
      FROM public.task_usage_events
      WHERE user_id = ${userId}::uuid
        AND local_date = ${localDate}::date
        AND status NOT IN ('failed', 'cancelled')
    `;
    const dailyUsed = Number(dailyRow?.used || 0);
    if (dailyUsed >= limits.dailyLimit) {
      return {
        allowed: false,
        reason: 'daily_limit',
        used: dailyUsed,
        limit: limits.dailyLimit,
        hourlyUsed: 0,
        hourlyLimit: limits.hourlyLimit,
        tier: limits.plan,
        daily_reset_at: dailyResetAt,
        next_unlock_at: dailyResetAt,
      };
    }
    const [hourlyRow] = await sql`
      SELECT COUNT(*)::int AS used, MIN(started_at) AS oldest
      FROM public.task_usage_events
      WHERE user_id = ${userId}::uuid
        AND started_at > (now() - interval '60 minutes')
        AND status NOT IN ('failed', 'cancelled')
    `;
    const hourlyUsed = Number(hourlyRow?.used || 0);
    if (hourlyUsed >= limits.hourlyLimit) {
      const oldestMs = hourlyRow?.oldest ? Date.parse(hourlyRow.oldest) : nowMs;
      const nextUnlockMs = Number.isFinite(oldestMs) ? oldestMs + ROLLING_HOUR_MS : nowMs + ROLLING_HOUR_MS;
      const nextUnlockAt = new Date(nextUnlockMs).toISOString();
      return {
        allowed: false,
        reason: 'hourly_limit',
        used: dailyUsed,
        limit: limits.dailyLimit,
        hourlyUsed,
        hourlyLimit: limits.hourlyLimit,
        tier: limits.plan,
        daily_reset_at: dailyResetAt,
        next_unlock_at: nextUnlockAt,
      };
    }
    return { allowed: true, limits };
  } catch {
    return { allowed: true };
  }
}

export async function handleDeskAct(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const goal = String(body.goal || '').trim().slice(0, 400);
  if (!goal) return res.status(400).json({ ok: false, error: 'Missing required field: goal' });

  const runId = String(body.run_id || body.runId || '').trim().slice(0, 80);
  const url = String(body.url || '').trim().slice(0, 1000);
  const title = String(body.title || '').trim().slice(0, 160);
  const domNodes = String(body.domNodes || '').trim().slice(0, 6000);
  const visibleText = String(body.visibleText || '').trim().slice(0, 4500);
  const historySteps = Array.isArray(body.historySteps) ? body.historySteps.slice(-8) : [];
  const openTabsSummary = String(body.openTabsSummary || '').trim().slice(0, 5000);
  const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);

  const sql = getNeonSql();

  // Only enforce daily quota before starting a new run (never blocks mid-run steps).
  if (historySteps.length === 0) {
    const quota = await checkQuotaForNewDeskRun(sql, auth.user.id, runId, tz);
    if (!quota.allowed) {
      return res.status(429).json({
        ok: false,
        code: 'QUOTA_EXCEEDED',
        error: `You've reached your daily task limit (${quota.used}/${quota.limit}).`,
        used: quota.used,
        limit: quota.limit,
        tier: quota.tier,
      });
    }
  }

  // Deterministic human handoff brake (CAPTCHA / login / OTP / checkout).
  const handoffReason = detectHumanHandoff({ url, title, visibleText });
  if (handoffReason && !openTabsSummary) {
    return res.status(200).json({
      ok: true,
      provider_used: 'safety_brake',
      ...normalizeDeskAction(null, { handoffReason, fallbackUrl: url }),
    });
  }

  try {
    const userPrompt = [
      `GOAL: ${goal}`,
      url ? `URL: ${url}` : '',
      title ? `TITLE: ${title}` : '',
      historySteps.length ? `HISTORY:\n${historySteps.map((s) => `- ${s}`).join('\n')}` : '',
      openTabsSummary ? `OPEN_TABS_SUMMARY:\n${openTabsSummary}` : '',
      domNodes ? `DOM_NODES:\n${domNodes}` : '',
      visibleText ? `VISIBLE_TEXT:\n${visibleText}` : '',
    ].filter(Boolean).join('\n\n');

    const llm = await callDeskJsonLlm({
      systemPrompt: DESK_ACT_SYSTEM_PROMPT,
      userPrompt,
      maxTokens: 700,
      temperature: 0.15,
    });

    const normalized = normalizeDeskAction(llm.parsed, { fallbackUrl: url });

    // Fair quota rule: charge at most ONCE per completed run, idempotently by run_id.
    if ((normalized.action === 'done' || normalized.action === 'compare') && normalized.result_card && runId) {
      await chargeCompletedDeskRunOnce(sql, auth.user.id, runId, goal, tz);
    }

    return res.status(200).json({
      ok: true,
      provider_used: llm.providerUsed,
      ...normalized,
    });
  } catch (err) {
    console.error('[deskEngine] /desk/act failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Desk AI unavailable right now. Quota unchanged.' });
  }
}

export async function handleDeskEvaluateWatch(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const condition = String(body.condition || '').trim().slice(0, 300);
  const url = String(body.url || '').trim().slice(0, 1000);
  const previousExcerpt = String(body.previousExcerpt || '').trim().slice(0, 2000);
  const currentExcerpt = String(body.currentExcerpt || '').trim().slice(0, 2500);

  if (!condition || !currentExcerpt) {
    return res.status(400).json({ ok: false, error: 'Missing required fields: condition and currentExcerpt' });
  }

  try {
    const userPrompt = [
      `CONDITION: ${condition}`,
      url ? `URL: ${url}` : '',
      previousExcerpt ? `PREVIOUS_EXCERPT:\n${previousExcerpt}` : '(First snapshot / scheduled digest)',
      `CURRENT_EXCERPT:\n${currentExcerpt}`,
    ].filter(Boolean).join('\n\n');

    const llm = await callDeskJsonLlm({
      systemPrompt: DESK_WATCH_SYSTEM_PROMPT,
      userPrompt,
      maxTokens: 280,
      temperature: 0.1,
    });

    return res.status(200).json({
      ok: true,
      provider_used: llm.providerUsed,
      ...normalizeWatchEvaluation(llm.parsed),
    });
  } catch (err) {
    console.error('[deskEngine] /desk/evaluate-watch failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Watch evaluation unavailable right now.' });
  }
}

const VALID_CHAT_ACTIONS = new Set([
  'open_url',
  'click',
  'type',
  'scroll',
  'read_page',
  'create_watch',
  'pause_for_user',
  'done',
]);

const DESK_CHAT_SYSTEM_PROMPT = `You are Desk, a calm, sharp, chat-first web assistant inside Mimore.
You hold continuous multi-turn conversations AND can drive an inline live browser when fresh web info, comparisons, stock/prices, or page actions are needed.

DECIDE BETWEEN TWO MODES:
1. "mode": "chat"
   - Use when the user is chatting normally or asking a follow-up question already answerable from thread context without opening a website.
   - Return "action": "done", "thinking_step": "", "reply": "<concise helpful answer>", "sources": [].
2. "mode": "browser_action"
   - Use when you need live web data, need to open/search/click/scroll/read a page, set up a price/page watch ("create_watch"), or finish browsing with a grounded reply ("done").
   - Available actions: "open_url" | "click" | "type" | "scroll" | "read_page" | "create_watch" | "pause_for_user" | "done".
   - Always include a crisp, human "thinking_step" (e.g. "Searching Flipkart for Moto Edge 60 Fusion…", "Reading product specs…").
   - For "create_watch", set "url", "watch_condition", and "watch_interval_minutes" (60, 180, 360, or 1440), plus a reassuring "reply".
   - SAFETY: NEVER submit payments, orders, logins, OTPs, or public posts. If a page shows CAPTCHA, login/OTP, or checkout, return "action": "pause_for_user" with a clear "pause_reason".
   - When you have enough facts to answer the user's question, return "action": "done" with a clean markdown "reply" and relevant "sources".

Return ONLY valid JSON:
{
  "mode": "chat | browser_action",
  "action": "open_url | click | type | scroll | read_page | create_watch | pause_for_user | done",
  "target_id": "#12",
  "text": null,
  "url": null,
  "watch_condition": null,
  "watch_interval_minutes": null,
  "thinking_step": "Short human status",
  "reply": "Clean conversational answer when ready",
  "sources": [{"title": "...", "url": "..."}],
  "pause_reason": null
}`;

export function normalizeDeskChatResponse(raw, { handoffReason = null, fallbackUrl = '' } = {}) {
  if (handoffReason) {
    return {
      mode: 'browser_action',
      action: 'pause_for_user',
      target_id: null,
      text: null,
      url: null,
      watch_condition: null,
      watch_interval_minutes: null,
      thinking_step: 'Paused — needs your tap',
      reply: handoffReason,
      sources: fallbackUrl && /^https?:\/\//i.test(fallbackUrl)
        ? [{ title: safeHost(fallbackUrl), url: fallbackUrl }]
        : [],
      pause_reason: handoffReason,
    };
  }

  const modeRaw = String(raw?.mode || '').trim().toLowerCase();
  const mode = modeRaw === 'browser_action' ? 'browser_action' : 'chat';

  let action = String(raw?.action || (mode === 'chat' ? 'done' : 'read_page')).trim().toLowerCase();
  if (action === 'tap') action = 'click';
  if (action === 'navigate') action = 'open_url';
  if (!VALID_CHAT_ACTIONS.has(action)) action = 'done';

  const targetId = raw?.target_id != null && String(raw.target_id).trim()
    ? String(raw.target_id).trim()
    : (raw?.node_id != null ? `#${String(raw.node_id).replace(/^#/, '')}` : null);
  const text = raw?.text != null && String(raw.text).trim() ? String(raw.text).trim().slice(0, 400) : null;
  const rawUrl = raw?.url != null && String(raw.url).trim() ? String(raw.url).trim() : null;
  const safeUrl = rawUrl && /^https?:\/\//i.test(rawUrl) ? rawUrl : null;
  const watchCondition = raw?.watch_condition != null && String(raw.watch_condition).trim()
    ? String(raw.watch_condition).trim().slice(0, 240)
    : null;
  const watchIntervalRaw = Number(raw?.watch_interval_minutes);
  const watchIntervalMinutes = Number.isFinite(watchIntervalRaw) && watchIntervalRaw >= 15
    ? Math.min(1440, Math.round(watchIntervalRaw))
    : (action === 'create_watch' ? 60 : null);

  const sources = Array.isArray(raw?.sources)
    ? raw.sources
        .map((s) => ({
          title: String(s?.title || s?.domain || s?.url || '').trim().slice(0, 80),
          url: String(s?.url || '').trim(),
        }))
        .filter((s) => /^https?:\/\//i.test(s.url))
        .slice(0, 6)
    : [];
  if (sources.length === 0 && action === 'done' && mode === 'browser_action' && fallbackUrl && /^https?:\/\//i.test(fallbackUrl)) {
    sources.push({ title: safeHost(fallbackUrl), url: fallbackUrl });
  }

  return {
    mode,
    action: mode === 'chat' ? 'done' : action,
    target_id: (action === 'click' || action === 'type') ? targetId : null,
    text,
    url: (action === 'open_url' || action === 'create_watch') ? safeUrl : null,
    watch_condition: action === 'create_watch' ? watchCondition : null,
    watch_interval_minutes: watchIntervalMinutes,
    thinking_step: String(raw?.thinking_step || raw?.status_line || '').trim().slice(0, 100),
    reply: String(raw?.reply || '').trim().slice(0, 3200),
    sources,
    pause_reason: action === 'pause_for_user'
      ? String(raw?.pause_reason || 'Needs your tap — login, OTP, or CAPTCHA.').trim().slice(0, 180)
      : null,
  };
}

export async function handleDeskChat(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const messages = Array.isArray(body.messages) ? body.messages.slice(-16) : [];
  if (messages.length === 0) {
    return res.status(400).json({ ok: false, error: 'Missing required field: messages' });
  }

  const turnId = String(body.turnId || body.turn_id || '').trim().slice(0, 80);
  const stepHistory = Array.isArray(body.stepHistory) ? body.stepHistory.slice(-10) : [];
  const activeTab = body.activeTab && typeof body.activeTab === 'object' ? body.activeTab : null;
  const openTabs = Array.isArray(body.openTabs) ? body.openTabs.slice(0, 8) : [];
  const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
  const lastUserMsg = [...messages].reverse().find((m) => String(m?.role || '').toLowerCase() === 'user')?.content || '';

  const sql = getNeonSql();

  // Only check daily limit at start of a fresh user turn (never mid-turn).
  if (stepHistory.length === 0) {
    const quota = await checkQuotaForNewDeskRun(sql, auth.user.id, turnId ? `turn_${turnId}` : '', tz);
    if (!quota.allowed) {
      return res.status(429).json({
        ok: false,
        code: 'QUOTA_EXCEEDED',
        error: `You've reached your daily task limit (${quota.used}/${quota.limit}).`,
        used: quota.used,
        limit: quota.limit,
        tier: quota.tier,
      });
    }
  }

  // Deterministic handoff brake when browsing a live tab with login / OTP / CAPTCHA / checkout.
  const tabUrl = String(activeTab?.url || '').trim();
  const tabTitle = String(activeTab?.title || '').trim();
  const tabVisible = String(activeTab?.visibleText || '').trim();
  if (activeTab && stepHistory.length > 0) {
    const handoffReason = detectHumanHandoff({ url: tabUrl, title: tabTitle, visibleText: tabVisible });
    if (handoffReason) {
      return res.status(200).json({
        ok: true,
        provider_used: 'safety_brake',
        ...normalizeDeskChatResponse(null, { handoffReason, fallbackUrl: tabUrl }),
      });
    }
  }

  try {
    const threadText = messages
      .map((m) => `${String(m?.role || 'user').toUpperCase()}: ${String(m?.content || '').trim().slice(0, 800)}`)
      .join('\n');

    const tabsText = openTabs.length > 0
      ? openTabs.map((t, i) => `${i + 1}. ${String(t?.title || '').slice(0, 60)} — ${String(t?.url || '').slice(0, 140)}`).join('\n')
      : '';

    const userPrompt = [
      `CONVERSATION:\n${threadText}`,
      tabsText ? `OPEN_TABS:\n${tabsText}` : '',
      stepHistory.length ? `STEPS_TAKEN_THIS_TURN:\n${stepHistory.map((s) => `- ${s}`).join('\n')}` : '',
      activeTab ? `ACTIVE_TAB:\nURL: ${tabUrl}\nTITLE: ${tabTitle}\nDOM_NODES:\n${String(activeTab.domNodes || '').slice(0, 5000)}\nVISIBLE_TEXT:\n${tabVisible.slice(0, 3500)}` : '',
    ].filter(Boolean).join('\n\n');

    const llm = await callDeskJsonLlm({
      systemPrompt: DESK_CHAT_SYSTEM_PROMPT,
      userPrompt,
      maxTokens: 780,
      temperature: 0.2,
    });

    const normalized = normalizeDeskChatResponse(llm.parsed, { fallbackUrl: tabUrl });

    // Charge idempotently at most ONCE per completed user turn when a final reply is delivered.
    if (normalized.action === 'done' && normalized.reply && turnId) {
      await chargeCompletedDeskRunOnce(sql, auth.user.id, `turn_${turnId}`, String(lastUserMsg).slice(0, 120), tz);
    }

    return res.status(200).json({
      ok: true,
      provider_used: llm.providerUsed,
      ...normalized,
    });
  } catch (err) {
    console.error('[deskEngine] /desk/chat failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Desk is temporarily unavailable. Quota unchanged.' });
  }
}

const RESEARCH_BUDGET_MS = 135000;
const HTTP_BATCH_SIZE = 5;
const HTTP_PAGE_TIMEOUT_MS = 5000;
const WAVE1_HTTP_LIMIT = 20;
const WAVE1_STEEL_LIMIT = 4;
const WAVE2_HTTP_LIMIT = 12;
const WAVE2_STEEL_LIMIT = 2;
const MAX_CANDIDATE_URLS = 50;
const SYNTHESIS_PROMPT_CHAR_BUDGET = 60000;
const LATEST_PAGE_MARKDOWN_CAP = 10000;
const EARLIER_PAGE_MARKDOWN_CAP = 2400;
const TOTAL_PROMPT_PAGES_CAP = 16500;

export function normalizeTaskMode(rawMode) {
  return String(rawMode || '').trim().toLowerCase() === 'deep' ? 'deep' : 'quick';
}

export function getResearchModeConfig(rawMode) {
  const mode = normalizeTaskMode(rawMode);
  if (mode === 'deep') {
    return {
      mode: 'deep',
      budgetMs: 215000,
      minQueries: 6,
      maxQueries: 8,
      maxCandidates: 75,
      wave1HttpLimit: 25,
      wave1SteelLimit: 4,
      enableWave2: true,
      wave2QueriesMax: 6,
      wave2HttpLimit: 22,
      wave2SteelLimit: 3,
      enableWave3: true,
      wave3CutoffElapsedMs: 150000,
      wave3QueriesMax: 3,
      wave3HttpLimit: 12,
      wave3SteelLimit: 2,
      synthMaxTokens: 4000,
      digestBudget: 76000,
      maxSources: 24,
      minRemainingForHttpMs: 26000,
      minRemainingForSteelMs: 24000,
    };
  }
  return {
    mode: 'quick',
    budgetMs: 55000,
    minQueries: 3,
    maxQueries: 4,
    maxCandidates: 28,
    wave1HttpLimit: 12,
    wave1SteelLimit: 2,
    enableWave2: false,
    wave2QueriesMax: 0,
    wave2HttpLimit: 0,
    wave2SteelLimit: 0,
    enableWave3: false,
    wave3CutoffElapsedMs: 0,
    wave3QueriesMax: 0,
    wave3HttpLimit: 0,
    wave3SteelLimit: 0,
    synthMaxTokens: 1800,
    digestBudget: 32000,
    maxSources: 12,
    minRemainingForHttpMs: 16000,
    minRemainingForSteelMs: 14000,
  };
}

export function sanitizeThreadTitle(rawTitle, fallbackPrompt = '') {
  const clean = String(rawTitle || '')
    .replace(/^["'`“”‘’]+|["'`“”‘’]+$/g, '')
    .replace(/[.!?:;,\s]+$/g, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (clean.length >= 3 && clean.length <= 58) {
    return clean;
  }
  const words = String(fallbackPrompt || '')
    .replace(/^["'`“”‘’]+|["'`“”‘’]+$/g, '')
    .replace(/https?:\/\/\S+/gi, (m) => extractDomain(m))
    .replace(/[^a-zA-Z0-9₹$€£+\-./&\s()]/g, ' ')
    .trim()
    .split(/\s+/)
    .filter(Boolean);
  if (words.length === 0) return 'New Desk chat';
  return words.slice(0, 6).join(' ').slice(0, 48).replace(/\s+\S*$/, (m) => (words.length > 6 ? '' : m)).trim() || 'Desk research';
}

export function stripTrailingSourcesSection(markdown) {
  let out = String(markdown || '').trim();
  // Remove trailing "Sources", "Sources Ledger", or "References" section containing URLs/citations.
  const trailingSectionRe = /\n{1,3}(?:#{1,4}\s*|\*{2})(?:sources(?:\s+ledger)?|references|citations|web\s+sources):?(?:\*{2})?:?\s*\n[\s\S]*$/i;
  const match = out.match(trailingSectionRe);
  if (match && /https?:\/\/|\[\d+\]|\-\s+\[/.test(match[0])) {
    out = out.slice(0, match.index).trim();
  }
  // Also trim orphan trailing horizontal rule left behind.
  out = out.replace(/\n+(?:---|\*\*\*)\s*$/, '').trim();
  return out;
}

export function extractFollowUpsAndCleanMarkdown(rawMarkdown, { checklist = [], lastUserMsg = '' } = {}) {
  let text = String(rawMarkdown || '').trim();
  let followUps = [];
  const markerRe = /<!--\s*FOLLOW_UPS\s*:\s*(\[[\s\S]*?\])\s*-->/i;
  const m = text.match(markerRe);
  if (m) {
    text = text.replace(markerRe, '').trim();
    try {
      const parsed = JSON.parse(m[1]);
      if (Array.isArray(parsed)) {
        followUps = parsed
          .map((item) => String(item || '').replace(/^["']|["']$/g, '').trim())
          .filter((item) => item.length >= 6 && item.length <= 72)
          .slice(0, 3);
      }
    } catch {
      followUps = [];
    }
  }
  text = stripTrailingSourcesSection(text);
  if (followUps.length === 0) {
    const cleanTopic = sanitizeThreadTitle('', lastUserMsg).slice(0, 32);
    if (checklist.length >= 2) {
      followUps = [
        `Compare pros and cons for ${cleanTopic}`,
        `Show hidden costs or edge cases`,
      ].slice(0, 2);
    } else if (cleanTopic && cleanTopic !== 'New Desk chat') {
      followUps = [
        `Dig deeper into ${cleanTopic} trade-offs`,
        `Compare top alternatives side by side`,
      ];
    }
  }
  return { markdown: text, followUps };
}

const PASSIVE_REFUSAL_RE = /\b(i haven['’]t fetched|i have not fetched|i haven['’]t searched|i can perform a quick (?:web )?search|if you['’]d like me to (?:search|check|look up|fetch)|just let me know to proceed|would you like me to (?:search|check|browse|fetch)|i don['’]t have live (?:access|browsing|internet)|let me know if you want me to look|i can['’]t access|i cannot access|i can['’]t check|unable to access your)\b/i;

export function isPassiveRefusalText(text) {
  return PASSIVE_REFUSAL_RE.test(String(text || ''));
}

const LOGIN_INTENT_RE = /\b(log\s*in|login|sign\s*in|signin|enter\s+(?:my\s+|the\s+)?(?:password|email|otp|credentials|pin)|i(?:'ll|\s+will)\s+(?:tell|give|share|send)\s+(?:you\s+)?(?:my\s+|the\s+)?(?:password|email|otp|credentials|login)|with\s+my\s+(?:password|email|login|account))\b/i;

const PERSISTENT_PROFILE_INTENT_RE = /\b(sign\s*in|log\s*in|login|signin|my\s+account|continue\s+with\s+google|sign\s+in\s+with\s+google)\b/i;

export const PERSISTENT_PROFILE_ACTIVE_NOTE =
  "PERSISTENT_PROFILE_ACTIVE: This browser holds the user's saved Google & site logins. When a site prompts to sign in and offers 'Continue with Google' / 'Sign in with Google' / Google One Tap, click it and select the signed-in Google account. If Google asks for a password, 2FA, 'This browser may not be secure', or device approval, pause and emit a Take Control handoff instead of guessing or abandoning the site.";

export const IRREVERSIBLE_ACTION_GUARDRAIL_NOTE =
  "APPROVAL_GUARDRAIL: Read, search, navigate, compare, and draft freely, but NEVER click final irreversible buttons (Send, Delete, Trash, Buy, Place order, Pay, Post, Publish, Submit, Transfer, Revoke) without explicit user approval via approval_required.";

const IRREVERSIBLE_BUTTON_RE = /\b(send(?:\s+(?:email|mail|message|reply|now))?|delete|trash|remove\s+account|buy(?:\s+now)?|place\s+(?:your\s+)?order|pay(?:\s+now)?|complete\s+purchase|post(?:\s+now|\s+comment|\s+update)?|publish|submit(?:\s+(?:order|form|payment|application))?|transfer|revoke)\b/i;

export function classifyIrreversibleWebAction(label, url = '') {
  const cleanLabel = String(label || '').trim();
  if (!cleanLabel) return null;
  if (!IRREVERSIBLE_BUTTON_RE.test(cleanLabel)) return null;
  const domain = url ? extractDomain(url) : 'this website';
  const verbMatch = cleanLabel.match(IRREVERSIBLE_BUTTON_RE);
  const verb = verbMatch ? verbMatch[0] : cleanLabel;
  return {
    domain,
    action_title: `${cleanLabel.slice(0, 60)} on ${domain}`,
    summary_fields: [
      { label: 'Site', value: domain },
      { label: 'Action', value: cleanLabel.slice(0, 80) },
      { label: 'Type', value: verb },
    ],
  };
}

const AUTHENTICATED_DOMAINS_RE = /(?:^|\.)(?:mail\.google\.com|gmail\.com|docs\.google\.com|drive\.google\.com|calendar\.google\.com|sheets\.google\.com|slides\.google\.com|keep\.google\.com|accounts\.google\.com|github\.com|notion\.so|linkedin\.com|amazon\.(?:in|com)|flipkart\.com|x\.com|twitter\.com)$/i;
const AUTHENTICATED_INTENT_RE = /\b(gmail|e-?mails?|inbox|unread|mails?|messages?|google\s+(?:docs?|drive|calendar|sheets?|slides?|keep|account)|calendar|github|pull\s+requests?|my\s+(?:account|orders?|emails?|inbox|messages?|mails?|calendar|docs?|drive|repos?|prs?|issues?|cart|notifications?|saved)|logged[- ]?in|signed[- ]?in|sign\s+in|log\s+in|check\s+my)\b/i;

export function shouldPersistBrowserProfile(text) {
  return PERSISTENT_PROFILE_INTENT_RE.test(String(text || ''));
}

export function shouldUseSavedE2BProfile(text, url = '') {
  const rawUrl = String(url || '').trim();
  if (rawUrl) {
    try {
      const host = new URL(rawUrl).hostname.toLowerCase();
      if (AUTHENTICATED_DOMAINS_RE.test(host)) return true;
    } catch {
      // ignore invalid URL
    }
  }
  const msg = String(text || '');
  if (AUTHENTICATED_INTENT_RE.test(msg)) return true;
  return shouldPersistBrowserProfile(msg);
}

export function inferAuthenticatedSeedUrl(text) {
  const msg = String(text || '').trim();
  if (!msg) return '';
  if (/\b(gmail|e-?mails?|inbox|unread|mails?|messages?)\b/i.test(msg)) {
    return 'https://mail.google.com/mail/u/0/#inbox';
  }
  if (/\b(google\s+calendar|calendar)\b/i.test(msg)) {
    return 'https://calendar.google.com';
  }
  if (/\b(google\s+docs?|my\s+docs?)\b/i.test(msg)) {
    return 'https://docs.google.com';
  }
  if (/\b(google\s+drive|my\s+drive)\b/i.test(msg)) {
    return 'https://drive.google.com';
  }
  if (/\b(google\s+sheets?|my\s+sheets?)\b/i.test(msg)) {
    return 'https://sheets.google.com';
  }
  if (/\b(github|pull\s+requests?|my\s+prs?|my\s+repos?|my\s+issues?)\b/i.test(msg)) {
    return 'https://github.com';
  }
  return '';
}

const EXPLICIT_FULL_URL_RE = /https?:\/\/[^\s<>"'`)\]]+/i;
const EXPLICIT_BARE_DOMAIN_RE = /\b((?:[a-z0-9-]+\.)+(?:app|dev|com|org|net|io|ai|in|co\.in|me|co|xyz|info|tech|site|online|gov|edu|uk|us|ca|au|de|fr|jp|sg|store|shop|cloud|pages\.dev|vercel\.app|netlify\.app)(?:\/[^\s<>"'`)\]]*)?)\b/i;

const LOGIN_HANDOFF_REASON =
  "For your security, Desk doesn't accept passwords in chat. Tap below to sign in directly in your browser.";

export function isLoginOrCredentialRequest(text) {
  return LOGIN_INTENT_RE.test(String(text || ''));
}

/**
 * Extracts and normalizes an explicit public URL or bare domain (e.g. `sparksin.vercel.app`)
 * from a user message, skipping non-URL abbreviations.
 */
export function extractExplicitUrlFromMessage(text) {
  const raw = String(text || '').trim();
  if (!raw) return '';

  const fullMatch = raw.match(EXPLICIT_FULL_URL_RE);
  if (fullMatch) {
    const cleaned = fullMatch[0].replace(/[.,;:!?)'"\]]+$/, '');
    return isSafePublicHttpUrl(cleaned) ? cleaned : '';
  }

  const domainMatch = raw.match(EXPLICIT_BARE_DOMAIN_RE);
  if (domainMatch) {
    const rawDomain = domainMatch[1].replace(/[.,;:!?)'"\]]+$/, '');
    const normalized = `https://${rawDomain}`;
    return isSafePublicHttpUrl(normalized) ? normalized : '';
  }
  return '';
}

const DESK_VISION_INSPECT_SYSTEM_PROMPT = `You are Desk's vision assistant inside Mimore. Look directly and carefully at the attached image(s) and read the user's message.

RULES:
- First accurately identify what is ACTUALLY visible in the image(s) (objects, sky/phenomena, text/OCR, products, charts, UI, location clues). Be concrete and honest — never invent details you cannot see.
- Decide "needs_web_search":
  - Set "needs_web_search": false for pure visual prompts like "see this", "what is this?", "explain this photo", "describe it", "read this", "solve this", "how does this look?", or anything answerable directly from the image. Put your complete, natural, well-structured Markdown answer in "reply_markdown".
  - Set "needs_web_search": true ONLY if the user explicitly wants live web info about what's in the image (e.g., current price, reviews, where to buy, latest news, detailed product specs, comparisons).
- When "needs_web_search": true, write 2–4 concrete "queries" that explicitly name the identified "subject" from the image (NEVER write vague queries like "see this" or "this photo").
- Always write a clean 3–6 word "thread_title" matching what's actually in the image.
- Use clean natural Markdown (Claude/ChatGPT/Gemini style): plain opening sentences, clean headings/bullets only when helpful, NO ">" callout boxes, NO "==highlight==" markers.

Return ONLY valid JSON:
{
  "thread_title": "Short Polished Title",
  "image_description": "Concrete 1-3 sentence visual description of what is actually in the image",
  "subject": "Short 2-5 word subject label",
  "needs_web_search": false,
  "reply_markdown": "Complete natural answer when needs_web_search is false",
  "queries": [],
  "checklist": [],
  "follow_ups": ["2-3 relevant 4-8 word follow-up prompts"]
}`;

const PURE_VISUAL_PROMPT_RE = /^\s*(?:see\s+this|look\s+at\s+this|check\s+this|what(?:'s|\s+is)\s+this(?:\s+(?:image|photo|picture|screenshot|pic|thing|object))?|explain\s+(?:this|it)(?:\s+(?:image|photo|picture|screenshot))?|describe\s+(?:this|it)(?:\s+(?:image|photo|picture|screenshot))?|what\s+(?:do\s+you\s+)?see|read\s+this|transcribe\s+this|tell\s+me\s+about\s+this(?:\s+(?:image|photo|picture|screenshot))?|analyze\s+this|review\s+this|what\s+is\s+in\s+this\s+(?:image|photo|picture|screenshot))[?!.\s]*$/i;
const WEB_LOOKUP_PROMPT_RE = /\b(price|cost|buy|where to buy|reviews?|specs?|specifications?|compare|vs\.?|latest|news|release date|how much|worth it|alternatives?|discount|flipkart|amazon|india price)\b/i;

export function isPureVisualRequest(text) {
  const cleaned = String(text || '').trim();
  if (!cleaned) return true;
  if (WEB_LOOKUP_PROMPT_RE.test(cleaned)) return false;
  return PURE_VISUAL_PROMPT_RE.test(cleaned);
}

const DESK_ROUTER_PLAN_SYSTEM_PROMPT = `You are Desk's autonomous Research Planner inside Mimore.
Given the user's conversation, latest message, any attached image(s), and requested TASK_MODE ("quick" or "deep"), decide whether to answer directly ("chat") OR run live web research ("research").

CRITICAL RULES:
- ALWAYS generate a crisp, polished 3–6 word "thread_title" (no quotes, no trailing period, e.g., "Small Local LLMs Late 2026" or "Chandigarh to Manali Budget Trip").
- If one or more images are attached, INSPECT THEM CAREFULLY:
  - If the user asks to describe, read text/OCR, explain, solve, review, or critique what's in the image alone, answer completely and accurately using "mode": "chat" and put your polished Markdown response in "reply_markdown".
  - If the user asks for live prices, comparisons, specs, latest news, or shopping info about something visible in the image, identify the exact product/model/text from the image and use "mode": "research" with targeted search queries containing that exact name.
- Use "mode": "chat" ONLY for pure chit-chat, image-only analysis, simple math, writing/rewriting, or follow-ups already completely answered in CONVERSATION.
- Use "mode": "research" for ANY question involving live prices, specs, comparisons, trips/itineraries, buses/trains/flights, hotels/hostels, weather, news, reviews, budgets, schedules, or current facts.
- NEVER ask the user for permission to search or browse!
- When "mode": "research":
  - For TASK_MODE="quick": write 3–4 focused, diverse search "queries" and 3–4 "checklist" facts.
  - For TASK_MODE="deep": write 6–8 deep, orthogonal search "queries" (covering official docs/primary sources, pricing/tariffs, independent benchmarks/reviews, recent 2026 updates, edge cases, and competing alternatives) and a strict 5–7 point "checklist".
- Optional "watch" (ONLY if user explicitly asks to monitor/track a price or page change): return "mode": "chat" with a reassuring "reply_markdown" and "watch": {"url":"https://...","condition":"...","interval_minutes":60}.

Return ONLY valid JSON:
{
  "thread_title": "Short Polished Title",
  "mode": "chat | research",
  "reply_markdown": "Complete answer ONLY when mode='chat'",
  "queries": ["query 1", "query 2", "query 3"],
  "checklist": ["fact 1", "fact 2", "fact 3"],
  "follow_ups": ["Optional 4-8 word next question"],
  "watch": null
}`;

const DESK_GAP_CHECK_SYSTEM_PROMPT = `You are Desk's research gap checker.
Compare the gathered evidence notes against the user's verification checklist.
Identify any missing numbers, outdated dates, conflicting claims across sources, or unverified official primary specs.
Return targeted follow-up search queries aimed at primary docs, live pricing, or independent benchmarks.

Return ONLY valid JSON:
{
  "complete": true,
  "missing_items": ["item still vague, conflicting, or missing"],
  "followup_queries": ["targeted follow-up query 1", "targeted follow-up query 2"]
}`;

const DESK_SYNTHESIS_SYSTEM_PROMPT = `You are Desk, Mimore's sharp, calm research assistant. Write in the crisp, clean editorial style of Claude, ChatGPT, or Gemini — effortless to scan, natural, and well-paced.

STYLE & FORMATTING RULES:
- Start directly with 1–2 concise sentences of plain prose answering the user's core question (do NOT open or close with blockquotes ">" or robotic openers like "Below is an exhaustive comparison...").
- Use clean ## and ### headings, concise **bold-lead** bullet points, and short paragraphs with breathing room.
- Include a clean GitHub-Flavored Markdown table (| Option | ... | with | :--- | alignment row) whenever comparing options, prices, specs, schedules, or budgets.
- Do NOT wrap conclusions or verdicts in ">" callout boxes or use "==highlight==" markers. Use normal **bold** sparingly for standout numbers or recommendations.
- If images were attached, incorporate what you directly observe in the images accurately alongside your web findings.

INLINE CITATIONS & SOURCES DISCIPLINE:
- Cite factual claims inline using numbered brackets like [1], [2] matching the exact indices in NUMBERED_SOURCES below.
- Do NOT write a "Sources", "Sources Ledger", or "References" section or raw URL dump at the bottom of your Markdown body — the app displays sources natively in a dedicated Sources drawer.

FOLLOW-UP SUGGESTIONS:
- On the very last line of your output, append EXACTLY one HTML comment containing 2–3 sharp, specific 4–8 word next-step prompts:
<!--FOLLOW_UPS: ["Prompt one", "Prompt two", "Prompt three"]-->

HARD PROHIBITIONS:
- NEVER say "I haven't fetched...", "I haven't checked...", "I can perform a quick web search if you'd like", or "Just let me know to proceed".
- NEVER ask the user for permission to browse or research — you already did the research. Deliver the complete report now.`;

const HIGH_VALUE_URL_RE = /(?:price|pricing|fare|tariff|ticket|hotel|hostel|booking|makemytrip|goibibo|hostelworld|zostel|tripadvisor|gsmarena|91mobiles|smartprix|flipkart|amazon|weather|accuweather|timeanddate|imd|redbus|hrtc|abhibus|official|specs|review|compare|wikipedia|reuters|bloomberg|techcrunch|theverge)/i;

const LOW_VALUE_READ_RE = /\.(?:pdf|png|jpe?g|gif|webp|svg|ico|css|js|mp4|webm|mp3|zip|exe|apk)(?:[?#]|$)|\/(?:login|signin|signup|register|privacy|terms|cookies|cart|checkout)\b/i;

export function rankCandidateUrls(candidates, visitedSet = new Set()) {
  const seen = new Set();
  const scored = [];
  for (const c of candidates) {
    const rawUrl = String(c?.url || '').trim().split('#')[0];
    if (!isSafePublicHttpUrl(rawUrl) || isSearchEngineUrl(rawUrl) || LOW_VALUE_READ_RE.test(rawUrl)) continue;
    const key = rawUrl.toLowerCase();
    if (seen.has(key) || visitedSet.has(key)) continue;
    seen.add(key);

    let score = 0;
    const title = String(c?.title || extractDomain(rawUrl)).trim();
    const combined = `${title} ${rawUrl}`.toLowerCase();
    if (HIGH_VALUE_URL_RE.test(combined)) score += 5;
    if (/\.gov|\.edu|wikipedia\.org/i.test(rawUrl)) score += 3;
    if (/youtube\.com|facebook\.com|instagram\.com|twitter\.com|x\.com|reddit\.com/i.test(rawUrl)) score -= 2;
    if (c?.snippet && c.snippet.length > 40) score += 2;
    if (c?.fromSteelPriority) score += 4;
    if (rawUrl.length > 260) score -= 2;

    scored.push({
      url: rawUrl,
      title: title.slice(0, 100) || extractDomain(rawUrl),
      snippet: String(c?.snippet || '').slice(0, 280),
      score,
    });
  }
  return scored.sort((a, b) => b.score - a.score);
}

function buildFallbackQueries(userQuery, count = 4) {
  const clean = String(userQuery || '').trim().slice(0, 140);
  if (!clean) return [];
  const bank = [
    clean,
    `${clean} latest details prices 2026`,
    `${clean} comparison review benchmarks`,
    `${clean} official docs specifications`,
    `${clean} real user pros cons reddit`,
    `${clean} pricing alternatives cost breakdown`,
    `${clean} edge cases limitations updates`,
    `${clean} complete guide analysis`,
  ];
  return bank.slice(0, Math.max(3, Math.min(8, count)));
}

function buildEvidenceDigest({ searchResults = [], pages = [], maxTotalChars = SYNTHESIS_PROMPT_CHAR_BUDGET }) {
  const parts = [];
  let used = 0;

  if (searchResults.length > 0) {
    parts.push('## Search Engine Summaries & Results');
    for (let i = 0; i < searchResults.length; i++) {
      const sr = searchResults[i];
      const block = [
        `### Search ${i + 1}: ${sr.query}`,
        sr.summary ? sr.summary.slice(0, 1600) : '',
        ...(sr.sources || []).slice(0, 6).map((s) => `- [${s.title}](${s.url})${s.snippet ? `: ${s.snippet}` : ''}`),
      ].filter(Boolean).join('\n');
      if (used + block.length > maxTotalChars * 0.35) break;
      parts.push(block);
      used += block.length;
    }
  }

  if (pages.length > 0) {
    parts.push('## Read & Inspected Web Pages');
    const remaining = Math.max(4000, maxTotalChars - used);
    // Prioritize Steel-inspected pages with richer content, dividing remaining budget cleanly.
    const sorted = [...pages].sort((a, b) => {
      const aSteel = a.source === 'steel' ? 1 : 0;
      const bSteel = b.source === 'steel' ? 1 : 0;
      if (bSteel !== aSteel) return bSteel - aSteel;
      return (b.markdown?.length || 0) - (a.markdown?.length || 0);
    });
    const perPageCap = Math.max(800, Math.min(4500, Math.floor(remaining / Math.max(1, sorted.length))));
    for (let i = 0; i < sorted.length; i++) {
      const p = sorted[i];
      const md = String(p.markdown || '').trim().slice(0, perPageCap);
      if (!md) continue;
      const tag = p.source === 'steel' ? 'Steel live-rendered' : 'HTTP extracted';
      const block = `### Page ${i + 1} (${tag}): ${p.title}\nURL: ${p.url}\n${md}`;
      if (used + block.length > maxTotalChars) break;
      parts.push(block);
      used += block.length;
    }
  }

  return parts.join('\n\n');
}

function buildCompactGapCheckNotes({ checklist = [], searchResults = [], pages = [] }) {
  const lines = [];
  if (checklist.length > 0) {
    lines.push(`CHECKLIST:\n${checklist.map((c, i) => `${i + 1}. ${c}`).join('\n')}`);
  }
  lines.push(`PAGES_READ: ${pages.length} (${pages.filter((p) => p.source === 'steel').length} via Steel live browser)`);
  if (searchResults.length > 0) {
    lines.push('SEARCH_SUMMARIES:');
    for (const sr of searchResults.slice(0, 6)) {
      if (sr.summary) lines.push(`- ${sr.query}: ${sr.summary.slice(0, 450)}`);
    }
  }
  if (pages.length > 0) {
    lines.push('PAGE_EXCERPTS:');
    for (const p of pages.slice(0, 12)) {
      const snip = String(p.markdown || '').replace(/\s+/g, ' ').slice(0, 380);
      if (snip) lines.push(`- ${p.title} (${extractDomain(p.url)}): ${snip}`);
    }
  }
  return lines.join('\n').slice(0, 14000);
}

function buildFallbackReportFromEvidence({ lastUserMsg, searchResults = [], pages = [] }) {
  const lines = [`Here is what I found for **${String(lastUserMsg || 'your request').slice(0, 120)}**:`];
  for (const sr of searchResults.slice(0, 4)) {
    if (sr.summary) lines.push(`\n### ${sr.query}\n${sr.summary}`);
  }
  if (pages.length > 0) {
    lines.push('\n### Key Verified Sources');
    for (const p of pages.slice(0, 8)) {
      const excerpt = String(p.markdown || '').replace(/\s+/g, ' ').trim().slice(0, 220);
      lines.push(`- **[${p.title}](${p.url})** — ${excerpt}`);
    }
  }
  return lines.join('\n');
}

function normalizeSourcesList(rawSources, fallbackVisited = [], maxCount = 12) {
  const seen = new Set();
  const out = [];
  const pushIfValid = (title, url) => {
    const cleanUrl = String(url || '').trim();
    if (!isSafePublicHttpUrl(cleanUrl)) return;
    const key = cleanUrl.split('#')[0];
    if (seen.has(key)) return;
    seen.add(key);
    out.push({
      title: String(title || extractDomain(cleanUrl)).trim().slice(0, 80) || extractDomain(cleanUrl),
      url: key,
    });
  };
  if (Array.isArray(rawSources)) {
    for (const s of rawSources) {
      if (out.length >= maxCount) break;
      pushIfValid(s?.title || s?.domain, s?.url);
    }
  }
  if (out.length === 0 && Array.isArray(fallbackVisited)) {
    for (const p of fallbackVisited) {
      if (out.length >= maxCount) break;
      pushIfValid(p?.title, p?.url);
    }
  }
  return out;
}

export function normalizeDeskStreamDecision(raw, { visitedPages = [], searchResults = [], forceChat = false } = {}) {
  const modeRaw = String(raw?.mode || '').trim().toLowerCase();
  const candidateUrl = String(raw?.url || '').trim();
  const candidateQuery = String(raw?.query || '').trim().slice(0, 200);

  if (!forceChat && modeRaw === 'search' && candidateQuery) {
    return {
      mode: 'search',
      query: candidateQuery,
      url: null,
      status_text: String(raw?.status_text || `Searching for "${candidateQuery.slice(0, 50)}"…`)
        .trim()
        .slice(0, 90),
      reply_markdown: '',
      sources: [],
      watch: null,
    };
  }

  // Intercept search-engine URLs accidentally passed in mode="browse" -> route to fast search API!
  if (!forceChat && modeRaw === 'browse' && isSearchEngineUrl(candidateUrl)) {
    const extracted = extractSearchQueryFromUrl(candidateUrl);
    if (extracted) {
      return {
        mode: 'search',
        query: extracted,
        url: null,
        status_text: String(raw?.status_text || `Searching for "${extracted.slice(0, 50)}"…`)
          .trim()
          .slice(0, 90),
        reply_markdown: '',
        sources: [],
        watch: null,
      };
    }
  }

  const canBrowse = !forceChat && modeRaw === 'browse' && isSafePublicHttpUrl(candidateUrl) && !isSearchEngineUrl(candidateUrl);

  if (canBrowse) {
    return {
      mode: 'browse',
      query: null,
      url: candidateUrl,
      status_text: String(raw?.status_text || raw?.thinking_step || `Opening ${extractDomain(candidateUrl)}…`)
        .trim()
        .slice(0, 90),
      reply_markdown: '',
      sources: [],
      watch: null,
    };
  }

  let watch = null;
  if (raw?.watch && typeof raw.watch === 'object') {
    const wUrl = String(raw.watch.url || '').trim();
    const wCond = String(raw.watch.condition || '').trim().slice(0, 240);
    const wIvRaw = Number(raw.watch.interval_minutes);
    const wIv = Number.isFinite(wIvRaw) && wIvRaw >= 15 ? Math.min(1440, Math.round(wIvRaw)) : 60;
    if (isSafePublicHttpUrl(wUrl) && wCond) {
      watch = { url: wUrl, condition: wCond, interval_minutes: wIv };
    }
  }

  const fallbackSources = visitedPages.length > 0 ? visitedPages : searchResults.flatMap((s) => s.sources || []);
  const reply = String(raw?.reply_markdown || raw?.reply || '').trim().slice(0, 5000);
  return {
    mode: 'chat',
    query: null,
    url: null,
    status_text: String(raw?.status_text || raw?.thinking_step || '').trim().slice(0, 90),
    reply_markdown: reply,
    sources: normalizeSourcesList(raw?.sources, fallbackSources),
    watch,
  };
}

export function buildStreamPromptContext({
  messages = [],
  searchResults = [],
  visitedPages = [],
  visitedTabs = [],
  forceAnswer = false,
} = {}) {
  const threadText = messages
    .slice(-16)
    .map((m) => `${String(m?.role || 'user').toUpperCase()}: ${String(m?.content || '').trim().slice(0, 900)}`)
    .join('\n');

  const searchBlocks = searchResults.map((sr, i) => {
    const lines = [
      `SEARCH ${i + 1} (${sr.provider}): "${sr.query}"`,
      sr.summary ? `SUMMARY: ${sr.summary.slice(0, 1400)}` : '',
      Array.isArray(sr.sources) && sr.sources.length > 0
        ? `RESULTS:\n${sr.sources.slice(0, 6).map((s) => `- ${s.title} (${s.domain || extractDomain(s.url)}): ${s.url}${s.snippet ? ` — ${s.snippet}` : ''}`).join('\n')}`
        : '',
    ].filter(Boolean);
    return lines.join('\n');
  });

  const visitedUrls = visitedPages.map((p) => p.url);
  let remainingBudget = TOTAL_PROMPT_PAGES_CAP;
  const pageBlocks = [];
  for (let i = visitedPages.length - 1; i >= 0; i--) {
    const p = visitedPages[i];
    const isLatest = i === visitedPages.length - 1;
    const cap = Math.min(isLatest ? LATEST_PAGE_MARKDOWN_CAP : EARLIER_PAGE_MARKDOWN_CAP, remainingBudget);
    if (cap <= 200) break;
    const md = String(p.markdown || '').slice(0, cap);
    remainingBudget -= md.length;
    const linkCap = isLatest ? 15 : 5;
    const linksText = Array.isArray(p.links) && p.links.length > 0
      ? `LINKS:\n${p.links.slice(0, linkCap).map((l) => `- ${l.title}: ${l.url}`).join('\n')}`
      : '';
    pageBlocks.unshift(
      [
        `PAGE ${i + 1}: ${p.title || extractDomain(p.url)}`,
        `URL: ${p.url}`,
        md ? `CONTENT:\n${md}` : '(No readable text extracted)',
        linksText,
      ].filter(Boolean).join('\n'),
    );
  }

  const tabsSummary = visitedTabs.length > 0
    ? visitedTabs.map((t, idx) => `${idx + 1}. ${t.title} — ${t.url}`).join('\n')
    : '';

  return [
    `CONVERSATION:\n${threadText}`,
    tabsSummary ? `THREAD_TABS:\n${tabsSummary}` : '',
    searchBlocks.length > 0 ? `SEARCH_RESULTS:\n\n${searchBlocks.join('\n\n')}` : '',
    visitedUrls.length > 0 ? `VISITED_URLS (do not revisit):\n${visitedUrls.map((u) => `- ${u}`).join('\n')}` : '',
    pageBlocks.length > 0 ? `VISITED_PAGES:\n\n${pageBlocks.join('\n\n---\n\n')}` : '',
    forceAnswer
      ? 'INSTRUCTION: You have reached the browse limit for this turn. Return mode="chat" NOW with your best concise reply_markdown and grounded sources from SEARCH_RESULTS and VISITED_PAGES.'
      : '',
  ].filter(Boolean).join('\n\n');
}

function upsertVisitedTab(tabs, url, title) {
  const cleanUrl = String(url || '').trim().split('#')[0];
  if (!isSafePublicHttpUrl(cleanUrl)) return tabs;
  const cleanTitle = String(title || extractDomain(cleanUrl)).trim().slice(0, 100) || extractDomain(cleanUrl);
  const existingIdx = tabs.findIndex((t) => String(t.url || '').split('#')[0].toLowerCase() === cleanUrl.toLowerCase());
  if (existingIdx >= 0) {
    const next = [...tabs];
    next[existingIdx] = { ...next[existingIdx], title: cleanTitle, url: cleanUrl };
    return next;
  }
  const id = `tab_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 6)}`;
  return [...tabs, { id, title: cleanTitle, url: cleanUrl }].slice(-24);
}

/**
 * Core streaming agent loop (exported for deterministic unit testing).
 * Emits: step | frame | tab_update | handoff | done
 */
/**
 * Multi-Wave Deep Research Loop (SSE contract preserved identically):
 * Stage 0: Mode Router (Chat vs Research; anti-refusal guard)
 * Stage 1: Query Decomposition (4–6 independent sub-queries + verification checklist)
 * Stage 2: Wave 1 — Parallel Search (30–50 URLs) + Fast HTTP Batch Reader (12–20 pages) + Steel.dev Live Visual Inspection (3–5 pages)
 * Stage 3: Wave 2 — Iterative Gap-Check (2–3 refined queries + 8–15 pages + 1–2 Steel live scrapes)
 * Stage 4: Grounded Synthesis (tables, exact numbers/dates, clickable sources[], zero passive refusals)
 */
export async function runDeskChatStreamLoop({
  messages = [],
  existingTabs = [],
  seedUrl = '',
  images = [],
  taskMode = 'quick',
  isContinuation = false,
  emit,
  signal = null,
  isAborted = () => false,
  callLlm = callDeskJsonLlm,
  callSynthesis = callDeskSynthesisLlm,
  fetchSnapshot = (url, opts) => fetchSteelScrape(url, opts),
  fetchHttp = (url, opts) => fetchHttpPageMarkdown(url, { timeoutMs: HTTP_PAGE_TIMEOUT_MS, ...(opts || {}) }),
  searchWeb = (q, opts) => runFastWebSearch(q, process.env, { maxSources: 10, concise: false, timeoutMs: 9000, ...(opts || {}) }),
  createLiveSession = (opts) => createSteelLiveSession(opts),
  releaseLiveSessionFn = (sessionId) => releaseLiveSession(sessionId),
  sendCommands = (sessionId, commands, opts) => sendSteelCommands(sessionId, commands, opts),
  captureLiveSnapshot = (sessionId, opts) => captureLiveSessionSnapshot(sessionId, opts),
  captureSessionScreenshot = (sessionId, opts) => captureSteelSessionScreenshot(sessionId, opts),
  waitWhilePaused = (sessionId, opts) => waitWhileSessionPaused(sessionId, opts),
  waitForChallengeWindow = (sessionId, opts) => waitForChallengeTakeoverWindow(sessionId, opts),
  highlightAndAct = (sessionId, act, opts) => highlightAndActInSession(sessionId, act, opts),
  sleepFn = (ms) => new Promise((r) => setTimeout(r, ms)),
  challengeAutoWaitMs = 3000,
  challengeTakeoverWindowMs = 12000,
  ownerUserId = '',
  browserProfileId = '',
  persistBrowserProfile = false,
  signedInE2BActive = false,
  onBrowserProfileUsed = null,
  onBrowserProfileExpired = null,
  requestWebActionApproval = null,
  enableLiveSession = true,
  onLiveSessionCreated = () => {},
  onChargeQuota = async () => {},
  budgetMs,
  wave1HttpLimit,
  wave1SteelLimit,
  wave2HttpLimit,
  wave2SteelLimit,
  wave3HttpLimit,
  wave3SteelLimit,
  nowFn = () => Date.now(),
} = {}) {
  const checkAborted = () => Boolean(signal?.aborted || isAborted());
  let activeLiveSession = null;
  let activeProfileIdLoaded = '';
  let lastLiveUrl = '';
  let lastLiveTitle = '';
  let liveSessionFailed = false;
  let liveNavCount = 0;
  let commandsApiSupported = true;
  const handoffScratchpadNotes = [];
  const checkSessionStopped = () => checkAborted() || Boolean(activeLiveSession?.session_id && isLiveSessionReleased(activeLiveSession.session_id));

  const recordHandoffComplete = (currentUrl) => {
    const safeUrl = String(currentUrl || lastLiveUrl || 'the current page').trim();
    const note = `HUMAN_HANDOFF_COMPLETE: The user just took control of the browser and returned control to you. You are ALREADY on ${safeUrl}. Inspect the current snapshot and continue the remaining steps directly from this exact page. Do NOT navigate back to the homepage or restart the search unless the current page is broken.`;
    handoffScratchpadNotes.push(note);
    return note;
  };

  const ensureLiveSession = async () => {
    if (!enableLiveSession || liveSessionFailed || activeLiveSession || checkAborted()) return activeLiveSession;
    const created = await createLiveSession({
      signal,
      ownerUserId,
      profileId: browserProfileId || '',
      persistProfile: Boolean(browserProfileId && persistBrowserProfile),
      onProfileUsed: onBrowserProfileUsed,
      onProfileExpired: onBrowserProfileExpired,
    });
    if (checkAborted()) {
      if (created?.ok && created.session_id) {
        await releaseLiveSessionFn(created.session_id).catch(() => {});
      }
      return null;
    }
    if (created?.ok && created.session_id && created.view_only_url && created.interactive_url) {
      activeLiveSession = created;
      if (created.profile_id_active) {
        activeProfileIdLoaded = created.profile_id_active;
      }
      onLiveSessionCreated(created.session_id);
      emit('live_session', {
        session_id: created.session_id,
        provider: created.provider || 'steel',
        view_only_url: created.view_only_url,
        interactive_url: created.interactive_url,
      });
      return created;
    }
    // Silent fallback to static /v1/scrape flow
    console.warn(`[DeskBrowser] liveSession unavailable error=${String(created?.error || 'unknown').slice(0, 120)}`);
    liveSessionFailed = true;
    return null;
  };

  const pauseGate = async (fallbackUrl = '') => {
    if (!activeLiveSession?.session_id) return { proceed: !checkAborted(), resumed: false };
    const waitRes = await waitWhilePaused(activeLiveSession.session_id, { signal });
    if (waitRes.aborted || waitRes.released || checkSessionStopped()) {
      return { proceed: false, resumed: false };
    }
    if (waitRes.resumed) {
      // User finished interacting / logging in; capture fresh snapshot of exact page state.
      // NEVER re-run the initial navigate(startUrl) step.
      const freshSnap = await captureLiveSnapshot(activeLiveSession.session_id, { signal, fallbackUrl });
      const resumedUrl = freshSnap?.url || lastLiveUrl || fallbackUrl;
      const resumedDomain = resumedUrl ? extractDomain(resumedUrl) : 'current page';
      if (freshSnap?.url) {
        lastLiveUrl = freshSnap.url;
        lastLiveTitle = freshSnap.title || resumedDomain;
      }
      recordHandoffComplete(resumedUrl);
      emitStep(`Continuing from ${resumedDomain}`, resumedUrl);
      if (freshSnap?.ok) {
        recordPage(freshSnap, true);
      }
      return { proceed: true, resumed: true, freshSnap };
    }
    return { proceed: true, resumed: false };
  };

  const handleChallengeIfPresent = async (liveSnap, sessionId, fallbackUrl) => {
    const check = detectBotChallenge({
      url: liveSnap?.url || fallbackUrl,
      title: liveSnap?.title || '',
      markdown: liveSnap?.markdown || '',
      snapshotText: liveSnap?.snapshotText || '',
    });
    if (!check.isChallenge) {
      return { snap: liveSnap, skipped: false, aborted: false, resumedFromChallenge: false };
    }

    // 1. Wait ~3 seconds once and re-snapshot in case Steel Stealth auto-clears the JS challenge.
    if (challengeAutoWaitMs > 0) {
      await sleepFn(challengeAutoWaitMs);
    }
    if (checkSessionStopped()) return { snap: liveSnap, skipped: false, aborted: true, resumedFromChallenge: false };

    const retrySnap = await captureLiveSnapshot(sessionId, { signal, fallbackUrl });
    if (checkSessionStopped()) return { snap: retrySnap, skipped: false, aborted: true, resumedFromChallenge: false };

    const recheck = detectBotChallenge({
      url: retrySnap?.url || fallbackUrl,
      title: retrySnap?.title || '',
      markdown: retrySnap?.markdown || '',
      snapshotText: retrySnap?.snapshotText || '',
    });
    if (!recheck.isChallenge && retrySnap?.ok) {
      return { snap: retrySnap, skipped: false, aborted: false, resumedFromChallenge: false };
    }

    // 2. Still blocked: inform user and give a clean 12-second Take control window.
    const chUrl = retrySnap?.url || liveSnap?.url || fallbackUrl;
    const chDomain = extractDomain(chUrl);
    emitStep('Site asked for quick human verification', chUrl);
    emit('challenge_detected', {
      session_id: sessionId,
      domain: chDomain,
      url: chUrl,
      message: 'Tap Take control to pass the check, or wait to try another site',
      window_ms: challengeTakeoverWindowMs,
    });

    const decision = await waitForChallengeWindow(sessionId, {
      signal,
      windowMs: challengeTakeoverWindowMs,
    });
    if (decision.aborted || decision.released || checkSessionStopped()) {
      return { snap: retrySnap, skipped: false, aborted: true, resumedFromChallenge: false };
    }
    if (decision.userTookControl && decision.resumed) {
      const unlocked = await captureLiveSnapshot(sessionId, { signal, fallbackUrl: chUrl });
      const unlockedUrl = unlocked?.url || chUrl;
      lastLiveUrl = unlockedUrl;
      lastLiveTitle = unlocked?.title || extractDomain(unlockedUrl);
      recordHandoffComplete(unlockedUrl);
      emitStep(`Continuing from ${extractDomain(unlockedUrl)}`, unlockedUrl);
      return { snap: unlocked, skipped: false, aborted: false, resumedFromChallenge: true };
    }

    // 3. No takeover within 12s -> pivot cleanly to alternative sources.
    emitStep(`Skipping ${chDomain}, trying another source`, chUrl);
    return { snap: retrySnap, skipped: true, aborted: false, resumedFromChallenge: false };
  };
  const safeImages = sanitizeAttachedImages(images);
  const cfg = getResearchModeConfig(taskMode);
  const effectiveBudgetMs = Number.isFinite(budgetMs) ? budgetMs : cfg.budgetMs;
  const effWave1Http = Number.isFinite(wave1HttpLimit) ? wave1HttpLimit : cfg.wave1HttpLimit;
  const effWave1Steel = Number.isFinite(wave1SteelLimit) ? wave1SteelLimit : cfg.wave1SteelLimit;
  const effWave2Http = Number.isFinite(wave2HttpLimit) ? wave2HttpLimit : cfg.wave2HttpLimit;
  const effWave2Steel = Number.isFinite(wave2SteelLimit) ? wave2SteelLimit : cfg.wave2SteelLimit;
  const effWave3Http = Number.isFinite(wave3HttpLimit) ? wave3HttpLimit : cfg.wave3HttpLimit;
  const effWave3Steel = Number.isFinite(wave3SteelLimit) ? wave3SteelLimit : cfg.wave3SteelLimit;

  const startMs = nowFn();
  const elapsedMs = () => Math.max(0, nowFn() - startMs);
  const remainingMs = () => effectiveBudgetMs - elapsedMs();
  let stepCounter = 0;

  let visitedTabs = Array.isArray(existingTabs)
    ? existingTabs
        .filter((t) => isSafePublicHttpUrl(t?.url))
        .slice(-24)
        .map((t, i) => ({
          id: String(t?.id || `tab_prev_${i}`),
          title: String(t?.title || extractDomain(t.url)).slice(0, 100),
          url: String(t.url).split('#')[0],
        }))
    : [];

  const searchResults = [];
  const searchedQueries = new Set();
  const candidatePool = [];
  const readPages = [];
  const visitedSet = new Set();
  const stepsSummary = [];
  let steelUsedCount = 0;
  let livePagesCount = 0;

  const lastUserMsg = [...messages].reverse().find((m) => String(m?.role || '').toLowerCase() === 'user')?.content || '';
  const userMessageCount = messages.filter((m) => String(m?.role || '').toLowerCase() === 'user').length;
  const shouldGenerateTitle = !isContinuation && userMessageCount <= 1;
  let generatedTitle = shouldGenerateTitle ? sanitizeThreadTitle('', lastUserMsg) : '';

  const conversationText = messages
    .slice(-16)
    .map((m) => `${String(m?.role || 'user').toUpperCase()}: ${String(m?.content || '').trim().slice(0, 900)}`)
    .join('\n');

  const emitStep = (statusText, url = '') => {
    if (checkAborted()) return;
    stepCounter += 1;
    const cleanText = String(statusText || 'Thinking')
      .replace(/[…]+$/g, '')
      .trim()
      .slice(0, 90);
    const entry = {
      step_id: stepCounter,
      status_text: cleanText || 'Thinking',
      ...(url ? { url } : {}),
    };
    stepsSummary.push(entry);
    emit('step', entry);
  };

  const countUniqueSources = () => {
    const urls = new Set();
    for (const p of readPages) {
      if (p?.url) urls.add(p.url.split('#')[0].toLowerCase());
    }
    for (const sr of searchResults) {
      for (const s of sr.sources || []) {
        if (s?.url) urls.add(s.url.split('#')[0].toLowerCase());
      }
    }
    return urls.size;
  };

  const buildDoneMeta = (extraSourcesCount = null, extraFollowUps = []) => ({
    task_mode: cfg.mode,
    elapsed_ms: elapsedMs(),
    sources_count: extraSourcesCount != null ? extraSourcesCount : countUniqueSources(),
    live_pages_count: livePagesCount,
    ...(generatedTitle ? { thread_title: generatedTitle } : {}),
    ...(Array.isArray(extraFollowUps) && extraFollowUps.length > 0 ? { follow_ups: extraFollowUps } : {}),
  });

  const recordPage = (snap, emitTab = true) => {
    const finalUrl = String(snap.url || '').trim().split('#')[0];
    if (!finalUrl || !isSafePublicHttpUrl(finalUrl)) return false;
    visitedSet.add(finalUrl.toLowerCase());
    const finalTitle = String(snap.title || extractDomain(finalUrl)).trim().slice(0, 120);
    const existingIdx = readPages.findIndex((p) => p.url.toLowerCase() === finalUrl.toLowerCase());
    const pageRecord = {
      url: finalUrl,
      title: finalTitle,
      markdown: String(snap.markdown || ''),
      links: Array.isArray(snap.links) ? snap.links : [],
      source: snap.source || 'http_fallback',
    };
    if (existingIdx >= 0) {
      readPages[existingIdx] = pageRecord;
    } else {
      readPages.push(pageRecord);
    }
    if (snap.source === 'steel') {
      livePagesCount = readPages.filter((p) => p.source === 'steel').length;
    }
    if (emitTab) {
      visitedTabs = upsertVisitedTab(visitedTabs, finalUrl, finalTitle);
      emit('tab_update', { tabs: visitedTabs });
    }
    return true;
  };

  const inspectWithSteel = async (targetUrl, { forceHandoffOnBlock = false } = {}) => {
    const cleanUrl = String(targetUrl || '').trim().split('#')[0];
    if (!isSafePublicHttpUrl(cleanUrl) || isSearchEngineUrl(cleanUrl)) return { skipped: true };
    if (checkSessionStopped() || remainingMs() < cfg.minRemainingForSteelMs) return { skipped: true };

    const domain = extractDomain(cleanUrl);
    // Try live interactive Steel session + Commands API first for visible 20 FPS WebRTC browsing.
    const live = await ensureLiveSession();
    if (live?.session_id && commandsApiSupported && !checkSessionStopped()) {
      const gate0 = await pauseGate(cleanUrl);
      if (!gate0.proceed) return { aborted: true };

      emitStep(`Opening ${domain}`, cleanUrl);
      const navRes = await sendCommands(
        live.session_id,
        [{ command: 'navigate', url: cleanUrl }],
        { signal },
      );
      if (checkSessionStopped()) return { aborted: true };

      if (!navRes?.ok) {
        // Commands API unavailable or rejected on this Steel tier -> fall back cleanly to static scrape.
        if (navRes?.status === 404 || navRes?.status === 405 || navRes?.status === 501) {
          commandsApiSupported = false;
        }
      } else {
        liveNavCount += 1;
        lastLiveUrl = cleanUrl;
        lastLiveTitle = domain;

        const gate1 = await pauseGate(cleanUrl);
        if (!gate1.proceed) return { aborted: true };

        let liveSnap = gate1.resumed && gate1.freshSnap
          ? gate1.freshSnap
          : await captureLiveSnapshot(live.session_id, { signal, fallbackUrl: cleanUrl });
        if (checkSessionStopped()) return { aborted: true };

        if (liveSnap?.url) {
          lastLiveUrl = liveSnap.url;
          upsertPersistedSessionState(live.session_id, {
            ownerUserId,
            status: 'running',
            currentUrl: liveSnap.url,
          }).catch(() => {});
        }
        if (liveSnap?.title) lastLiveTitle = liveSnap.title;

        // Graceful Cloudflare / bot-check handoff (auto-wait 3s, then 12s Take Control window before pivoting).
        if (!gate1.resumed) {
          const chOutcome = await handleChallengeIfPresent(liveSnap, live.session_id, cleanUrl);
          if (chOutcome.aborted) return { aborted: true };
          if (chOutcome.skipped) return { skipped: true, challenge_timeout: true };
          liveSnap = chOutcome.snap || liveSnap;
          if (liveSnap?.url) lastLiveUrl = liveSnap.url;
          if (liveSnap?.title) lastLiveTitle = liveSnap.title;
        }

        // If a login/CAPTCHA wall appears on a live session, emit handoff with session_id
        // and wait cleanly up to 3 minutes for the user to Take control & Resume!
        if (liveSnap?.needs_user_browser && (forceHandoffOnBlock || (seedUrl && cleanUrl.toLowerCase() === seedUrl.split('#')[0].toLowerCase()))) {
          const handoffUrl = liveSnap.fallback_url || cleanUrl;
          const reason = liveSnap.reason || 'Sign in or complete the check in the live browser, then tap Done, resume Desk.';
          visitedTabs = upsertVisitedTab(visitedTabs, handoffUrl, liveSnap.title || domain);
          emit('tab_update', { tabs: visitedTabs });
          emit('handoff', { reason, url: handoffUrl, session_id: live.session_id });

          await pauseLiveSession(live.session_id, { ownerUserId, currentUrl: handoffUrl });
          const afterUser = await pauseGate(handoffUrl);
          if (!afterUser.proceed) {
            return { aborted: true };
          }
          if (afterUser.freshSnap) {
            liveSnap = afterUser.freshSnap;
          }
        }

        // Smoothly scroll down to reveal pricing/spec tables visibly on the WebRTC stream.
        if (!checkSessionStopped() && liveSnap?.maxScroll > 260 && remainingMs() > cfg.minRemainingForSteelMs) {
          const gateScroll = await pauseGate(lastLiveUrl || cleanUrl);
          if (!gateScroll.proceed) return { aborted: true };
          emitStep(
            /pricing|plans|cost|fare|tariff/i.test(liveSnap.markdown || cleanUrl)
              ? 'Checking pricing table'
              : 'Scrolling to specifications',
            lastLiveUrl || cleanUrl,
          );
          await sendCommands(
            live.session_id,
            [{ command: 'scroll', direction: 'down', amount: 520 }],
            { signal },
          );
        }

        // On the primary live page, softly highlight & click one relevant tab/pricing/specs link if present.
        if (
          !checkSessionStopped() &&
          liveNavCount === 1 &&
          liveSnap?.snapshotText &&
          remainingMs() > cfg.minRemainingForSteelMs + 6000
        ) {
          const explore = pickInteractiveExploreTarget(liveSnap.snapshotText);
          if (explore) {
            const gateClick = await pauseGate(lastLiveUrl || cleanUrl);
            if (!gateClick.proceed) return { aborted: true };
            const targetUrlNow = lastLiveUrl || cleanUrl;
            const guarded = classifyIrreversibleWebAction(explore.label, targetUrlNow);
            if (guarded && typeof requestWebActionApproval === 'function') {
              emitStep(`Waiting for approval on ${guarded.domain}`, targetUrlNow);
              const aprRes = await requestWebActionApproval({
                domain: guarded.domain,
                url: targetUrlNow,
                label: explore.label,
                actionTitle: guarded.action_title,
                summaryFields: guarded.summary_fields,
              });
              if (!aprRes || aprRes.decision !== 'approve') {
                emitStep(`Cancelled ${explore.label}`, targetUrlNow);
                return { ok: true, page: liveSnap, approvalCancelled: true };
              }
            }
            emitStep(`Opening ${explore.label}`, targetUrlNow);
            await highlightAndAct(
              live.session_id,
              { action: 'click', target: explore.ref, label: explore.label },
              { signal },
            );
            let afterClick = await captureLiveSnapshot(live.session_id, { signal, fallbackUrl: lastLiveUrl || cleanUrl });
            if (checkSessionStopped()) return { aborted: true };
            const postClickChallenge = await handleChallengeIfPresent(afterClick, live.session_id, lastLiveUrl || cleanUrl);
            if (postClickChallenge.aborted) return { aborted: true };
            if (!postClickChallenge.skipped && postClickChallenge.snap) {
              afterClick = postClickChallenge.snap;
            }
            if (afterClick?.ok && afterClick.markdown.length >= 160) {
              liveSnap = {
                ...afterClick,
                markdown: `${liveSnap.markdown}\n\n---\n\n${afterClick.markdown}`.slice(0, 12000),
              };
              lastLiveUrl = afterClick.url || lastLiveUrl;
              lastLiveTitle = afterClick.title || lastLiveTitle;
            }
          }
        }

        if (liveSnap?.ok) {
          steelUsedCount += 1;
          recordPage(liveSnap, true);
          return { ok: true, page: liveSnap };
        }
      }
    }

    // Silent fallback: existing static /v1/scrape snapshot flow
    emitStep(`Reading ${domain}`, cleanUrl);
    const snap = await fetchSnapshot(cleanUrl, { screenshot: true, delayMs: 1000, preferHttpFallback: true, signal });
    if (checkSessionStopped()) return { aborted: true };

    steelUsedCount += 1;
    if (snap.needs_user_browser && (forceHandoffOnBlock || (seedUrl && cleanUrl.toLowerCase() === seedUrl.split('#')[0].toLowerCase()))) {
      const handoffUrl = snap.fallback_url || cleanUrl;
      const reason = snap.reason || 'This page requires your browser (login, CAPTCHA, or human check).';
      visitedTabs = upsertVisitedTab(visitedTabs, handoffUrl, snap.title || domain);
      emit('tab_update', { tabs: visitedTabs });
      if (snap.screenshot_base64) {
        emit('frame', {
          url: snap.url || handoffUrl,
          title: snap.title || domain,
          screenshot_base64: snap.screenshot_base64,
        });
      }
      emit('handoff', { reason, url: handoffUrl, ...(activeLiveSession?.session_id ? { session_id: activeLiveSession.session_id } : {}) });
      emit('done', {
        reply_markdown: '',
        sources: [],
        steps_summary: stepsSummary,
        handoff: { reason, url: handoffUrl },
        error: false,
        quota_charged: false,
        ...buildDoneMeta(visitedTabs.length),
      });
      return { terminated: true };
    }

    if (!snap.ok) {
      return { error: snap.error || `Skipped ${domain}` };
    }

    recordPage(snap, true);
    if (snap.screenshot_base64) {
      emit('frame', {
        url: snap.url || cleanUrl,
        title: snap.title || domain,
        screenshot_base64: snap.screenshot_base64,
      });
    }
    return { ok: true, page: snap };
  };

  const runParallelSearches = async (queries) => {
    const cleanQueries = [];
    for (const q of queries) {
      const trimmed = String(q || '').trim().slice(0, 180);
      if (!trimmed) continue;
      const key = trimmed.toLowerCase();
      if (searchedQueries.has(key)) continue;
      searchedQueries.add(key);
      cleanQueries.push(trimmed);
    }
    if (cleanQueries.length === 0) return 0;

    const settled = await Promise.allSettled(cleanQueries.map((q) => searchWeb(q, { signal })));
    if (checkAborted()) return 0;

    let addedUrls = 0;
    settled.forEach((res, idx) => {
      if (res.status !== 'fulfilled' || !res.value) return;
      const hit = res.value;
      const sources = Array.isArray(hit.sources) ? hit.sources : [];
      searchResults.push({
        query: cleanQueries[idx],
        provider: hit.provider || 'search',
        summary: String(hit.summary || '').trim(),
        sources: sources.slice(0, 10),
      });
      for (const s of sources) {
        if (s?.url) {
          candidatePool.push({ url: s.url, title: s.title, snippet: s.snippet || '' });
          addedUrls += 1;
        }
      }
    });
    return addedUrls;
  };

  const readHttpBatch = async (urls, limit) => {
    const queue = urls.slice(0, limit);
    const sparseUrls = [];
    let readCount = 0;

    for (let i = 0; i < queue.length; i += HTTP_BATCH_SIZE) {
      if (checkAborted() || remainingMs() < cfg.minRemainingForHttpMs) break;
      const chunk = queue.slice(i, i + HTTP_BATCH_SIZE);
      const settled = await Promise.allSettled(chunk.map((item) => fetchHttp(item.url, { signal })));
      if (checkAborted()) break;

      let chunkAdded = false;
      settled.forEach((res, idx) => {
        const item = chunk[idx];
        const key = item.url.split('#')[0].toLowerCase();
        visitedSet.add(key);
        if (res.status === 'fulfilled' && res.value?.ok && (res.value.markdown || '').length >= 120) {
          recordPage(res.value, false);
          visitedTabs = upsertVisitedTab(visitedTabs, res.value.url || item.url, res.value.title || item.title);
          readCount += 1;
          chunkAdded = true;
        } else {
          const needsBrowser = res.status === 'fulfilled' && res.value?.needs_user_browser;
          if (!needsBrowser) {
            sparseUrls.push({ ...item, fromSteelPriority: true });
          }
        }
      });
      if (chunkAdded) {
        emit('tab_update', { tabs: visitedTabs });
      }
    }
    return { readCount, sparseUrls };
  };

  const runFinalLiveScreenshotAndRelease = async () => {
    if (!activeLiveSession?.session_id) return;
    const sessionId = activeLiveSession.session_id;
    activeLiveSession = null;
    try {
      if (!checkAborted() && !isLiveSessionReleased(sessionId) && lastLiveUrl) {
        const b64 = await captureSessionScreenshot(sessionId, { signal, targetUrl: lastLiveUrl });
        if (b64 && !checkAborted()) {
          emit('frame', {
            url: lastLiveUrl,
            title: lastLiveTitle || extractDomain(lastLiveUrl),
            screenshot_base64: b64,
          });
        }
      }
    } catch {
      // never block session release
    } finally {
      unregisterLiveSession(sessionId);
      await releaseLiveSessionFn(sessionId).catch(() => {});
    }
  };

  try {
  // Direct URL fast-path + clean login handoff (BEFORE LLM planning — never triggers blunt refusals!).
  const effectiveSeedUrl = (seedUrl && isSafePublicHttpUrl(seedUrl))
    ? seedUrl
    : (extractExplicitUrlFromMessage(lastUserMsg) || (signedInE2BActive ? inferAuthenticatedSeedUrl(lastUserMsg) : ''));
  const wantsLogin = isLoginOrCredentialRequest(lastUserMsg);
  let directAuthenticatedPageRead = false;

  console.log(
    `[DeskBrowser] loop_start signedIn=${signedInE2BActive} seed=${effectiveSeedUrl ? extractDomain(effectiveSeedUrl) : 'none'} ` +
      `wantsLogin=${wantsLogin} aborted=${checkAborted()} remainingMs=${remainingMs()}`,
  );

  if (effectiveSeedUrl) {
    if (shouldGenerateTitle) {
      generatedTitle = extractDomain(effectiveSeedUrl);
    }
    const seeded = await inspectWithSteel(effectiveSeedUrl, { forceHandoffOnBlock: true });
    console.log(
      `[DeskBrowser] seed_result ok=${Boolean(seeded?.ok)} skipped=${Boolean(seeded?.skipped)} ` +
        `aborted=${Boolean(seeded?.aborted)} needsBrowser=${Boolean(seeded?.needs_user_browser)} readPages=${readPages.length}`,
    );
    if (seeded.aborted || seeded.terminated) return;

    if (wantsLogin) {
      const handoffUrl = seeded.page?.url || effectiveSeedUrl;
      visitedTabs = upsertVisitedTab(visitedTabs, handoffUrl, seeded.page?.title || extractDomain(handoffUrl));
      emit('tab_update', { tabs: visitedTabs });
      emit('handoff', { reason: LOGIN_HANDOFF_REASON, url: handoffUrl });
      emit('done', {
        reply_markdown: '',
        sources: [],
        steps_summary: stepsSummary,
        handoff: { reason: LOGIN_HANDOFF_REASON, url: handoffUrl },
        error: false,
        quota_charged: false,
        ...buildDoneMeta(visitedTabs.length),
      });
      return;
    }

    if (seeded.ok && readPages.length > 0 && signedInE2BActive) {
      directAuthenticatedPageRead = true;
    }

    if (seeded.ok && Array.isArray(seeded.page?.links)) {
      for (const l of seeded.page.links.slice(0, 12)) {
        if (l?.url) candidatePool.push({ url: l.url, title: l.title, snippet: '' });
      }
    }
  } else if (wantsLogin) {
    emitStep('Opening your browser');
    emit('done', {
      reply_markdown: "For your security, Desk doesn't accept passwords or OTPs in chat. Share the site link so I can open it, then tap \"Open in browser\" to sign in directly.",
      sources: [],
      steps_summary: stepsSummary,
      error: false,
      quota_charged: false,
      ...buildDoneMeta(0),
    });
    return;
  }

  // Direct answer from the user's already signed-in E2B browser tab (never let Router LLM refuse Gmail/Docs/etc.!).
  if (directAuthenticatedPageRead && readPages.length > 0 && safeImages.length === 0) {
    const page = readPages[0];
    const pageHost = extractDomain(page.url).toLowerCase();
    const looksLoggedOutGoogle =
      /(?:^|\.)(?:workspace\.google\.com|accounts\.google\.com)$/i.test(pageHost) ||
      /\/intl\/.*\/gmail/i.test(String(page.url || ''));
    if (looksLoggedOutGoogle) {
      const msg = 'Your saved browser session isn’t signed in to Google yet. Open Profile → Browser Sign-In, finish signing in until you see your Google Account, and tap Done · Save login.';
      emit('handoff', { reason: msg, url: 'https://accounts.google.com' });
      emit('done', {
        reply_markdown: msg,
        sources: [],
        steps_summary: stepsSummary,
        handoff: { reason: msg, url: 'https://accounts.google.com' },
        error: false,
        quota_charged: false,
        ...buildDoneMeta(0, []),
      });
      return;
    }
    emitStep(`Reading ${extractDomain(page.url)}`, page.url);
    const authUserPrompt = [
      `USER_REQUEST: ${lastUserMsg}`,
      `AUTHENTICATED_TAB_URL: ${page.url}`,
      `AUTHENTICATED_TAB_TITLE: ${page.title}`,
      'NOTE: The user already connected and signed in to their own private browser session. The text below was read directly from their authenticated tab. Answer their request accurately and concisely using ONLY what is visible in the page text below. Do NOT refuse or say you cannot access their account.',
      '',
      'PAGE_CONTENT:',
      String(page.markdown || '').slice(0, 14000),
    ].join('\n');
    try {
      const synthRes = await callSynthesis({
        systemPrompt: DESK_SYNTHESIS_SYSTEM_PROMPT,
        userPrompt: authUserPrompt,
        maxTokens: 1600,
        temperature: 0.2,
        signal,
      });
      const rawReply = String(synthRes?.text || '').trim();
      const cleanedAuth = extractFollowUpsAndCleanMarkdown(rawReply, { lastUserMsg });
      const reply = cleanedAuth.markdown;
      if (checkAborted()) return;
      if (reply) {
        const charged = !checkAborted() && Boolean(await onChargeQuota(Math.max(1, stepsSummary.length)));
        emit('done', {
          reply_markdown: reply,
          sources: [{ title: page.title || extractDomain(page.url), url: page.url }],
          steps_summary: stepsSummary,
          error: false,
          quota_charged: charged,
          ...buildDoneMeta(1, cleanedAuth.followUps),
        });
        return;
      }
    } catch (err) {
      console.warn('[deskEngine] authenticated page synthesis failed:', err?.message || err);
    }
  }

  // Dedicated multimodal vision inspection FIRST when images are attached.
  // Never blindly search unrelated text like "see this" if vision fails or if the prompt is purely visual.
  let visionContext = null;
  let plan = null;
  const hasSavedProfileConfigured = Boolean(browserProfileId || signedInE2BActive);
  const profilePlannerNote = (activeProfileIdLoaded || hasSavedProfileConfigured)
    ? `\n\n${PERSISTENT_PROFILE_ACTIVE_NOTE}\n${IRREVERSIBLE_ACTION_GUARDRAIL_NOTE}`
    : `\n\n${IRREVERSIBLE_ACTION_GUARDRAIL_NOTE}`;

  if (safeImages.length > 0) {
    emitStep(safeImages.length === 1 ? 'Looking at your image' : 'Looking at your images');
    try {
      const visionRes = await callLlm({
        systemPrompt: DESK_VISION_INSPECT_SYSTEM_PROMPT,
        userPrompt: `TASK_MODE: ${cfg.mode}\nATTACHED_IMAGES: ${safeImages.length}\nUSER_MESSAGE: ${lastUserMsg || 'What is in this image?'}\nCONVERSATION:\n${conversationText}${profilePlannerNote}`,
        images: safeImages,
        maxTokens: 1600,
        temperature: 0.2,
        signal,
      });
      visionContext = visionRes?.parsed || null;
    } catch (err) {
      console.warn('[deskEngine] vision JSON inspection fallback:', err?.message || err);
    }
    if (checkAborted()) return;

    // Fallback to plain multimodal synthesis if structured JSON failed on the attached image.
    if (!visionContext) {
      try {
        const directSynth = await callSynthesis({
          systemPrompt: 'You are Desk, a calm visual assistant inside Mimore. Look closely at the attached image(s) and directly answer the user in clean, natural Markdown. Never invent details you cannot see and never use ">" callout boxes or "==highlight==" markers.',
          userPrompt: lastUserMsg || 'Describe what is in this image clearly.',
          images: safeImages,
          maxTokens: 1200,
          temperature: 0.25,
          signal,
        });
        const directText = String(directSynth?.text || '').trim();
        if (checkAborted()) return;
        if (directText) {
          const charged = !checkAborted() && Boolean(await onChargeQuota(Math.max(1, stepsSummary.length)));
          emit('done', {
            reply_markdown: stripTrailingSourcesSection(directText),
            sources: [],
            steps_summary: stepsSummary,
            error: false,
            quota_charged: charged,
            ...buildDoneMeta(0, []),
          });
          return;
        }
      } catch (err) {
        console.warn('[deskEngine] vision text fallback failed:', err?.message || err);
      }
      if (checkAborted()) return;
      emit('done', {
        reply_markdown: "I couldn't look at your image right now. Quota unchanged — please try again.",
        sources: [],
        steps_summary: stepsSummary,
        error: true,
        quota_charged: false,
        ...buildDoneMeta(0),
      });
      return;
    }

    if (shouldGenerateTitle && visionContext?.thread_title) {
      generatedTitle = sanitizeThreadTitle(visionContext.thread_title, visionContext.subject || lastUserMsg);
    }

    const visionNeedsSearch = Boolean(visionContext?.needs_web_search) && !isPureVisualRequest(lastUserMsg);
    const visionReply = String(visionContext?.reply_markdown || visionContext?.image_description || '').trim();
    if (!effectiveSeedUrl && !visionNeedsSearch && visionReply && !isPassiveRefusalText(visionReply)) {
      const visionFollowUps = Array.isArray(visionContext?.follow_ups)
        ? visionContext.follow_ups.map((x) => String(x || '').trim()).filter((x) => x.length >= 6 && x.length <= 72).slice(0, 3)
        : [];
      const charged = !checkAborted() && Boolean(await onChargeQuota(Math.max(1, stepsSummary.length)));
      emit('done', {
        reply_markdown: stripTrailingSourcesSection(visionReply),
        sources: [],
        steps_summary: stepsSummary,
        error: false,
        quota_charged: charged,
        ...buildDoneMeta(0, visionFollowUps),
      });
      return;
    }

    // Image requires web research — anchor plan strictly to the identified image subject & description.
    plan = {
      thread_title: visionContext.thread_title,
      mode: 'research',
      queries: Array.isArray(visionContext.queries) ? visionContext.queries : [],
      checklist: Array.isArray(visionContext.checklist) ? visionContext.checklist : [],
    };
  } else {
    emitStep('Thinking');
    try {
      const routerRes = await callLlm({
        systemPrompt: DESK_ROUTER_PLAN_SYSTEM_PROMPT,
        userPrompt: `TASK_MODE: ${cfg.mode}\nATTACHED_IMAGES: 0\nCONVERSATION:\n${conversationText}${seedUrl ? `\nSEED_URL: ${seedUrl}` : ''}${profilePlannerNote}`,
        images: [],
        maxTokens: 900,
        temperature: 0.15,
        signal,
      });
      plan = routerRes?.parsed || null;
    } catch (err) {
      console.warn('[deskEngine] planner LLM fallback:', err?.message || err);
    }
    if (checkAborted()) return;
  }

  if (shouldGenerateTitle && plan?.thread_title) {
    generatedTitle = sanitizeThreadTitle(plan.thread_title, visionContext?.subject || lastUserMsg);
  }

  const planMode = String(plan?.mode || 'research').trim().toLowerCase();
  const directReply = String(plan?.reply_markdown || '').trim();
  // Pure chat fast-path ONLY when no explicit URL, no passive refusal, and valid direct reply.
  if (
    !effectiveSeedUrl &&
    planMode === 'chat' &&
    directReply &&
    !isPassiveRefusalText(directReply)
  ) {
    let watch = null;
    if (plan?.watch && typeof plan.watch === 'object') {
      const wUrl = String(plan.watch.url || '').trim();
      const wCond = String(plan.watch.condition || '').trim().slice(0, 240);
      const wIvRaw = Number(plan.watch.interval_minutes);
      const wIv = Number.isFinite(wIvRaw) && wIvRaw >= 15 ? Math.min(1440, Math.round(wIvRaw)) : 60;
      if (isSafePublicHttpUrl(wUrl) && wCond) {
        watch = { url: wUrl, condition: wCond, interval_minutes: wIv };
      }
    }
    const planFollowUps = Array.isArray(plan?.follow_ups)
      ? plan.follow_ups.map((x) => String(x || '').trim()).filter((x) => x.length >= 6 && x.length <= 72).slice(0, 3)
      : [];
    const charged = !checkAborted() && Boolean(await onChargeQuota(Math.max(1, stepsSummary.length)));
    emit('done', {
      reply_markdown: stripTrailingSourcesSection(directReply),
      sources: [],
      steps_summary: stepsSummary,
      ...(watch ? { watch } : {}),
      error: false,
      quota_charged: charged,
      ...buildDoneMeta(0, planFollowUps),
    });
    return;
  }

  const queryAnchor = visionContext?.subject || visionContext?.image_description || '';
  let wave1Queries = Array.isArray(plan?.queries)
    ? plan.queries.map((q) => String(q || '').trim()).filter(Boolean).slice(0, cfg.maxQueries)
    : [];
  if (wave1Queries.length < Math.min(2, cfg.minQueries)) {
    const fallbackBase = queryAnchor ? `${queryAnchor} ${lastUserMsg}`.trim() : lastUserMsg;
    if (!queryAnchor && isPureVisualRequest(lastUserMsg)) {
      emit('done', {
        reply_markdown: "Please describe what you'd like me to look up.",
        sources: [],
        steps_summary: stepsSummary,
        error: false,
        quota_charged: false,
        ...buildDoneMeta(0),
      });
      return;
    }
    wave1Queries = buildFallbackQueries(fallbackBase, cfg.minQueries);
  }
  const checklist = Array.isArray(plan?.checklist)
    ? plan.checklist.map((c) => String(c || '').trim()).filter(Boolean).slice(0, cfg.mode === 'deep' ? 7 : 4)
    : [];

  emitStep('Searching the web');
  await runParallelSearches(wave1Queries);
  if (checkAborted()) return;

  const rankedWave1 = rankCandidateUrls(candidatePool, visitedSet).slice(0, cfg.maxCandidates);
  if (rankedWave1.length > 0 && effWave1Http > 0) {
    emitStep('Reading top pages');
  }

  const { sparseUrls } = await readHttpBatch(rankedWave1, effWave1Http);
  if (checkAborted()) return;

  const steelCandidatesWave1 = rankCandidateUrls(
    [
      ...sparseUrls,
      ...rankedWave1.slice(0, cfg.mode === 'deep' ? 10 : 5).map((c) => ({ ...c, fromSteelPriority: true })),
    ],
    new Set(),
  )
    .filter((c) => !readPages.some((p) => p.url.toLowerCase() === c.url.toLowerCase() && p.source === 'steel'))
    .slice(0, effWave1Steel);

  for (const cand of steelCandidatesWave1) {
    if (checkAborted() || remainingMs() < cfg.minRemainingForSteelMs) break;
    const outcome = await inspectWithSteel(cand.url);
    if (outcome.aborted || outcome.terminated) return;
  }

  let wave2GapResult = null;
  if (cfg.enableWave2 && !checkAborted() && remainingMs() > 55000 && (checklist.length > 0 || readPages.length < 18)) {
    try {
      const gapNotes = buildCompactGapCheckNotes({ checklist, searchResults, pages: readPages });
      const gapLlm = await callLlm({
        systemPrompt: DESK_GAP_CHECK_SYSTEM_PROMPT,
        userPrompt: `USER_QUESTION: ${lastUserMsg}${queryAnchor ? `\nIMAGE_SUBJECT: ${queryAnchor}` : ''}\nTARGET: Verify missing specs, live pricing, official docs, and competing details.\n\n${gapNotes}`,
        maxTokens: 600,
        temperature: 0.15,
        signal,
      });
      wave2GapResult = gapLlm?.parsed || null;
    } catch (err) {
      console.warn('[deskEngine] follow-up check skipped:', err?.message || err);
    }

    const followupQueries = Array.isArray(wave2GapResult?.followup_queries)
      ? wave2GapResult.followup_queries.map((q) => String(q || '').trim()).filter(Boolean).slice(0, cfg.wave2QueriesMax)
      : [];

    if (!checkAborted() && wave2GapResult?.complete === false && followupQueries.length > 0 && remainingMs() > 45000) {
      emitStep('Double-checking details');
      const poolBefore = candidatePool.length;
      await runParallelSearches(followupQueries);
      if (checkAborted()) return;

      const wave2New = rankCandidateUrls(candidatePool.slice(poolBefore), visitedSet).slice(0, effWave2Http + 8);
      const { sparseUrls: sparseWave2 } = await readHttpBatch(wave2New, effWave2Http);
      if (checkAborted()) return;

      const steelWave2 = rankCandidateUrls(
        [...sparseWave2, ...wave2New.slice(0, 6).map((c) => ({ ...c, fromSteelPriority: true }))],
        new Set(),
      )
        .filter((c) => !readPages.some((p) => p.url.toLowerCase() === c.url.toLowerCase() && p.source === 'steel'))
        .slice(0, effWave2Steel);

      for (const cand of steelWave2) {
        if (checkAborted() || remainingMs() < cfg.minRemainingForSteelMs) break;
        const outcome = await inspectWithSteel(cand.url);
        if (outcome.aborted || outcome.terminated) return;
      }
    }
  }

  if (
    cfg.enableWave3 &&
    !checkAborted() &&
    elapsedMs() < cfg.wave3CutoffElapsedMs &&
    remainingMs() > 40000
  ) {
    let wave3GapResult = null;
    try {
      const gapNotes = buildCompactGapCheckNotes({ checklist, searchResults, pages: readPages });
      const gapLlm = await callLlm({
        systemPrompt: DESK_GAP_CHECK_SYSTEM_PROMPT,
        userPrompt: `USER_QUESTION: ${lastUserMsg}${queryAnchor ? `\nIMAGE_SUBJECT: ${queryAnchor}` : ''}\nCheck for conflicting numbers, outdated claims, or missing facts.\n\n${gapNotes}`,
        maxTokens: 480,
        temperature: 0.12,
        signal,
      });
      wave3GapResult = gapLlm?.parsed || null;
    } catch (err) {
      console.warn('[deskEngine] final check skipped:', err?.message || err);
    }

    const wave3Queries = Array.isArray(wave3GapResult?.followup_queries)
      ? wave3GapResult.followup_queries.map((q) => String(q || '').trim()).filter(Boolean).slice(0, cfg.wave3QueriesMax)
      : [];

    if (!checkAborted() && wave3GapResult?.complete === false && wave3Queries.length > 0 && remainingMs() > 32000) {
      emitStep('Double-checking details');
      const poolBefore = candidatePool.length;
      await runParallelSearches(wave3Queries);
      if (checkAborted()) return;

      const wave3New = rankCandidateUrls(candidatePool.slice(poolBefore), visitedSet).slice(0, effWave3Http + 4);
      const { sparseUrls: sparseWave3 } = await readHttpBatch(wave3New, effWave3Http);
      if (checkAborted()) return;

      const steelWave3 = rankCandidateUrls(
        [...sparseWave3, ...wave3New.slice(0, 4).map((c) => ({ ...c, fromSteelPriority: true }))],
        new Set(),
      )
        .filter((c) => !readPages.some((p) => p.url.toLowerCase() === c.url.toLowerCase() && p.source === 'steel'))
        .slice(0, effWave3Steel);

      for (const cand of steelWave3) {
        if (checkAborted() || remainingMs() < cfg.minRemainingForSteelMs) break;
        const outcome = await inspectWithSteel(cand.url);
        if (outcome.aborted || outcome.terminated) return;
      }
    }
  }

  if (checkAborted()) return;

  const totalSourcesCount = countUniqueSources();
  if (readPages.length === 0 && searchResults.length === 0) {
    emit('done', {
      reply_markdown: 'Could not reach web search or target pages right now. Quota unchanged — please try again shortly.',
      sources: [],
      steps_summary: stepsSummary,
      error: true,
      quota_charged: false,
      ...buildDoneMeta(0),
    });
    return;
  }

  emitStep('Writing response');
  const evidenceDigest = buildEvidenceDigest({
    searchResults,
    pages: readPages,
    maxTotalChars: cfg.digestBudget,
  });
  const sourceFallbackList = [
    ...readPages.map((p) => ({ title: p.title, url: p.url })),
    ...searchResults.flatMap((sr) => sr.sources || []),
  ];
  const finalSources = normalizeSourcesList([], sourceFallbackList, cfg.maxSources);
  const numberedSourcesBlock = finalSources
    .map((s, idx) => `[${idx + 1}] ${s.title} — ${s.url}`)
    .join('\n');

  let rawSynthesis = '';
  try {
    const synthPrompt = [
      `TASK_MODE: ${cfg.mode}`,
      handoffScratchpadNotes.length > 0 ? handoffScratchpadNotes.join('\n') : '',
      visionContext?.image_description
        ? `VERIFIED_IMAGE_CONTENT (${visionContext.subject || 'attached image'}):\n${visionContext.image_description}`
        : '',
      `CONVERSATION:\n${conversationText}`,
      checklist.length > 0 ? `MUST_COVER:\n${checklist.map((c) => `- ${c}`).join('\n')}` : '',
      numberedSourcesBlock ? `NUMBERED_SOURCES (cite inline as [1], [2], ...; do NOT repeat as a Sources section at the end):\n${numberedSourcesBlock}` : '',
      `EVIDENCE_LEDGER (${readPages.length} pages read, ${totalSourcesCount} unique sources):\n\n${evidenceDigest}`,
    ].filter(Boolean).join('\n\n');

    const synthRes = await callSynthesis({
      systemPrompt: DESK_SYNTHESIS_SYSTEM_PROMPT,
      userPrompt: synthPrompt,
      images: safeImages,
      maxTokens: cfg.synthMaxTokens,
      temperature: 0.25,
      signal,
    });
    rawSynthesis = String(synthRes?.text || '').trim();
  } catch (err) {
    if (checkAborted()) return;
    console.error('[deskEngine] synthesis failed:', err?.message || err);
  }
  if (checkAborted()) return;

  let { markdown: finalMarkdown, followUps } = extractFollowUpsAndCleanMarkdown(rawSynthesis, {
    checklist,
    lastUserMsg: queryAnchor || lastUserMsg,
  });

  // Anti-refusal fallback: never send a passive punt or empty answer when we gathered real evidence.
  if (!finalMarkdown || isPassiveRefusalText(finalMarkdown)) {
    finalMarkdown = stripTrailingSourcesSection(
      buildFallbackReportFromEvidence({ lastUserMsg: queryAnchor || lastUserMsg, searchResults, pages: readPages }),
    );
  }

  if (checkAborted()) return;
  await runFinalLiveScreenshotAndRelease();
  const charged = Boolean(await onChargeQuota(Math.max(1, stepsSummary.length)));
  emit('done', {
    reply_markdown: finalMarkdown,
    sources: finalSources,
    steps_summary: stepsSummary,
    error: false,
    quota_charged: charged,
    ...buildDoneMeta(totalSourcesCount, followUps),
  });
  } finally {
    await runFinalLiveScreenshotAndRelease();
  }
}

/**
 * POST /desk/session/control
 * Human-in-the-loop controls for an active live Steel.dev session:
 * - pause: halts Desk browser commands immediately while user interacts (up to 3 min max)
 * - resume: clears pause flag and lets Desk continue seamlessly from the current page
 * - release: immediately releases the Steel session to protect credits
 */
export async function handleDeskSessionControl(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const sessionId = String(body.session_id || body.sessionId || '').trim();
  const action = String(body.action || '').trim().toLowerCase();

  if (!sessionId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: session_id' });
  }
  if (action !== 'pause' && action !== 'resume' && action !== 'release') {
    return res.status(400).json({ ok: false, error: 'action must be pause, resume, or release' });
  }

  if (action === 'pause') {
    const out = await pauseLiveSession(sessionId, { ownerUserId: auth.user.id });
    return res.status(out.ok ? 200 : (out.status || 400)).json(out);
  }
  if (action === 'resume') {
    const out = await resumeLiveSession(sessionId, { ownerUserId: auth.user.id });
    return res.status(out.ok ? 200 : (out.status || 400)).json(out);
  }
  const out = await releaseLiveSession(sessionId, { ownerUserId: auth.user.id });
  return res.status(out.ok ? 200 : (out.status || 400)).json(out);
}

export async function handleDeskChatStream(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const messages = Array.isArray(body.messages) ? body.messages.slice(-16) : [];
  if (messages.length === 0) {
    return res.status(400).json({ ok: false, error: 'Missing required field: messages' });
  }

  const turnId = String(body.turnId || body.turn_id || '').trim().slice(0, 80);
  const threadId = body.thread_id ?? body.threadId ?? '';
  const isContinuation = Boolean(body.is_continuation ?? body.isContinuation);
  const taskMode = normalizeTaskMode(body.task_mode || body.taskMode);
  const seedUrl = String(body.seedUrl || body.seed_url || '').trim().slice(0, 1000);
  const attachedImages = sanitizeAttachedImages(body.images);
  const existingTabs = Array.isArray(body.existingTabs || body.tabs) ? (body.existingTabs || body.tabs).slice(-24) : [];
  const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
  const lastUserMsg = [...messages].reverse().find((m) => String(m?.role || '').toLowerCase() === 'user')?.content || '';

  const { runKey, isContinuation: groupedContinuation } = resolveDeskChargeKey({
    threadId,
    turnId,
    isContinuation,
  });

  const sql = getNeonSql();
  const quota = await checkQuotaForNewDeskRun(sql, auth.user.id, runKey, tz);
  if (!quota.allowed) {
    const isHourly = quota.reason === 'hourly_limit';
    return res.status(429).json({
      ok: false,
      code: 'QUOTA_EXCEEDED',
      reason: quota.reason || 'daily_limit',
      error: isHourly
        ? `${quota.tier === 'pro' ? 'Pro' : 'Free'} plan allows ${quota.hourlyLimit} tasks per rolling hour.`
        : `You've reached your daily task limit (${quota.used}/${quota.limit}).`,
      used: quota.used,
      limit: quota.limit,
      hourly_used: quota.hourlyUsed,
      hourly_limit: quota.hourlyLimit,
      tier: quota.tier,
      daily_reset_at: quota.daily_reset_at,
      next_unlock_at: quota.next_unlock_at,
      next_eligible_at: quota.next_unlock_at,
      resets_at: quota.daily_reset_at,
    });
  }

  const jobId = `job_${String(turnId || Date.now()).replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 48)}`;
  const threadIdStr = String(threadId || '').trim();
  const abortController = new AbortController();
  let clientDisconnected = false;
  let explicitlyStopped = false;
  let activeSessionId = '';
  let activeSessionProvider = 'steel';
  let lastLiveUrls = {};
  let latestStepText = 'Thinking';
  let latestThreadTitle = sanitizeThreadTitle('', lastUserMsg);

  const pauseAndRecordE2BVm = async (sid) => {
    const resPause = await pauseE2BSandbox(sid).catch(() => ({ ok: false, paused: false }));
    if (resPause?.paused !== false) {
      await upsertUserVm(auth.user.id, { sandboxId: sid, status: 'paused' }, { sql }).catch(() => {});
    }
    await upsertPersistedSessionState(sid, {
      ownerUserId: auth.user.id,
      status: 'released',
      sql,
    }).catch(() => {});
  };

  const checkExplicitStop = async () => {
    if (explicitlyStopped) return true;
    const stopped = await isDeskJobStopped(jobId);
    if (stopped) {
      explicitlyStopped = true;
      try { abortController.abort(); } catch {}
      if (activeSessionId) {
        const sid = activeSessionId;
        activeSessionId = '';
        if (activeSessionProvider === 'e2b') {
          pauseAndRecordE2BVm(sid).catch(() => {});
        } else {
          releaseLiveSession(sid, { ownerUserId: auth.user.id }).catch(() => {});
        }
      }
      return true;
    }
    return false;
  };

  // Phase 2.1: Client disconnect does NOT abort the background job!
  // It lets the server finish and notify via FCM. Only explicit POST /desk/job/stop aborts.
  const markDisconnected = () => {
    clientDisconnected = true;
  };
  req.on('aborted', markDisconnected);
  req.on('close', () => {
    if (!res.writableEnded) markDisconnected();
  });
  res.on('close', () => {
    if (!res.writableEnded) markDisconnected();
  });

  await createOrUpdateDeskJob({
    job_id: jobId,
    thread_id: threadIdStr,
    owner_user_id: auth.user.id,
    status: 'running',
    current_step: latestStepText,
    thread_title: latestThreadTitle,
  });

  res.statusCode = 200;
  res.setHeader('Content-Type', 'text/event-stream; charset=utf-8');
  res.setHeader('Cache-Control', 'no-cache, no-transform');
  res.setHeader('X-Accel-Buffering', 'no');
  if (typeof res.flushHeaders === 'function') res.flushHeaders();

  const writeSse = (eventName, payload) => {
    if (clientDisconnected || res.writableEnded || res.destroyed) return;
    try {
      res.write(`event: ${eventName}\ndata: ${JSON.stringify(payload)}\n\n`);
    } catch {
      clientDisconnected = true;
    }
  };

  // Send periodic SSE heartbeat comments so proxies and clients keep the stream alive.
  const sseHeartbeatTimer = setInterval(() => {
    if (clientDisconnected || res.writableEnded || res.destroyed) {
      clearInterval(sseHeartbeatTimer);
      return;
    }
    try {
      res.write(': keepalive\n\n');
    } catch {
      clientDisconnected = true;
      clearInterval(sseHeartbeatTimer);
    }
  }, 8000);
  if (typeof sseHeartbeatTimer.unref === 'function') sseHeartbeatTimer.unref();
  if (typeof res.on === 'function') {
    res.on('error', () => {
      clientDisconnected = true;
      clearInterval(sseHeartbeatTimer);
    });
    res.on('close', () => {
      clientDisconnected = true;
      clearInterval(sseHeartbeatTimer);
    });
  }

  const emit = (eventName, payload) => {
    writeSse(eventName, payload);

    // Mirror key events into `desk_jobs` + trigger FCM pushes when appropriate
    if (eventName === 'step' && payload?.status_text) {
      latestStepText = String(payload.status_text).slice(0, 120);
      createOrUpdateDeskJob({
        job_id: jobId,
        thread_id: threadIdStr,
        owner_user_id: auth.user.id,
        status: 'running',
        current_step: latestStepText,
        steel_session_id: activeSessionId,
        live_urls: lastLiveUrls,
        thread_title: latestThreadTitle,
      }).catch(() => {});
      checkExplicitStop().catch(() => {});
    } else if (eventName === 'live_session' && payload?.session_id) {
      activeSessionId = payload.session_id;
      if (payload.provider === 'e2b') {
        activeSessionProvider = 'e2b';
      } else if (activeSessionProvider !== 'e2b') {
        activeSessionProvider = 'steel';
      }
      lastLiveUrls = {
        session_id: payload.session_id,
        provider: activeSessionProvider,
        view_only_url: payload.view_only_url || '',
        interactive_url: payload.interactive_url || '',
      };
      createOrUpdateDeskJob({
        job_id: jobId,
        thread_id: threadIdStr,
        owner_user_id: auth.user.id,
        status: 'running',
        current_step: latestStepText,
        provider: activeSessionProvider,
        session_id: activeSessionId,
        steel_session_id: activeSessionId,
        live_urls: lastLiveUrls,
        thread_title: latestThreadTitle,
      }).catch(() => {});
    } else if (eventName === 'challenge_detected' || eventName === 'handoff') {
      const dom = payload?.domain || (payload?.url ? extractDomain(payload.url) : 'website');
      createOrUpdateDeskJob({
        job_id: jobId,
        thread_id: threadIdStr,
        owner_user_id: auth.user.id,
        status: 'waiting_for_user',
        current_step: `Action needed on ${dom}`,
        steel_session_id: activeSessionId,
        live_urls: lastLiveUrls,
        thread_title: latestThreadTitle,
      }).catch(() => {});
      sendPushToUser(auth.user.id, {
        title: `Action needed on ${dom}`,
        body: 'Tap to take control and continue.',
        threadId: threadIdStr,
        kind: 'take_control',
      }).catch(() => {});
    } else if (eventName === 'done') {
      const finalMd = String(payload?.reply_markdown || '');
      const titleOut = String(payload?.thread_title || latestThreadTitle || 'Desk chat');
      latestThreadTitle = titleOut;
      createOrUpdateDeskJob({
        job_id: jobId,
        thread_id: threadIdStr,
        owner_user_id: auth.user.id,
        status: payload?.error ? 'failed' : (explicitlyStopped ? 'stopped' : 'completed'),
        current_step: payload?.error ? 'Failed' : 'Done',
        steel_session_id: '',
        live_urls: {},
        final_markdown: finalMd,
        sources: Array.isArray(payload?.sources) ? payload.sources : [],
        follow_ups: Array.isArray(payload?.follow_ups) ? payload.follow_ups : [],
        thread_title: titleOut,
      }).catch(() => {});

      if (clientDisconnected && !payload?.error && !explicitlyStopped) {
        sendPushToUser(auth.user.id, {
          title: 'Research ready',
          body: titleOut,
          threadId: threadIdStr,
          kind: 'run_completed',
        }).catch(() => {});
      }
    }
  };

  // Emit job metadata immediately so Android can track or explicitly stop it
  writeSse('job', { job_id: jobId, thread_id: threadIdStr, status: 'running' });

  // Universal portable encrypted profile lookup (one isolated profile per owner_uid).
  // Keep this lightweight — NEVER pull multi-MB archive blobs unless resuming a paused VM fails!
  let savedBrowserProfileId = '';
  let persistProfileForRun = false;
  let useE2BProfileForRun = false;
  let pausedUserVmId = '';
  let hasPortableProfile = false;
  let hasSnapshotColumn = false;
  const effectiveIntentUrl = seedUrl || extractExplicitUrlFromMessage(lastUserMsg);
  const hasE2BKey = Boolean(String(process.env.E2B_API_KEY || '').trim());
  const wantsE2BAuth = shouldUseSavedE2BProfile(lastUserMsg, effectiveIntentUrl);
  try {
    const [profileRow, vmRow] = await Promise.all([
      getUserBrowserProfile(auth.user.id, { sql }).catch(() => null),
      hasE2BKey && wantsE2BAuth ? getUserVm(auth.user.id, { sql }).catch(() => null) : Promise.resolve(null),
    ]);
    if (vmRow?.sandbox_id) {
      pausedUserVmId = vmRow.sandbox_id;
    }
    if (profileRow?.status === 'ready') {
      savedBrowserProfileId = profileRow.steel_profile_id || '';
      hasSnapshotColumn = Boolean(profileRow.has_snapshot);
      hasPortableProfile = Boolean(hasSnapshotColumn || profileRow.steel_profile_id || pausedUserVmId);
      persistProfileForRun = shouldPersistBrowserProfile(lastUserMsg);
    }
    if (hasE2BKey && wantsE2BAuth && (pausedUserVmId || (profileRow?.status === 'ready' && hasSnapshotColumn))) {
      useE2BProfileForRun = true;
      activeSessionProvider = 'e2b';
    }
    console.log(
      `[DeskBrowser] route_check hasE2BKey=${hasE2BKey} wantsE2BAuth=${wantsE2BAuth} ` +
        `profileStatus=${profileRow?.status || 'none'} hasSnapshot=${hasSnapshotColumn} ` +
        `pausedVm=${pausedUserVmId || 'none'} useE2B=${useE2BProfileForRun}`,
    );
  } catch (err) {
    console.warn('[deskEngine] browser profile lookup skipped:', String(err?.message || err).slice(0, 100));
  }

  const requestWebActionApproval = async ({ domain, url: actionUrl, label, actionTitle, summaryFields }) => {
    const apr = await createApprovalRequest({
      jobId,
      threadId: threadIdStr,
      ownerUserId: auth.user.id,
      provider: domain,
      toolName: 'web_click',
      actionTitle,
      summaryFields,
      payload: { domain, url: actionUrl, label },
    });
    await createOrUpdateDeskJob({
      job_id: jobId,
      thread_id: threadIdStr,
      owner_user_id: auth.user.id,
      status: 'waiting_for_approval',
      current_step: `Approve action on ${domain}`,
      steel_session_id: activeSessionId,
      live_urls: lastLiveUrls,
      thread_title: latestThreadTitle,
    });
    emit('approval_required', {
      approval_id: apr.approval_id,
      domain,
      provider: domain,
      action_title: apr.action_title,
      summary_fields: summaryFields,
    });
    sendPushToUser(auth.user.id, {
      title: `Approve action on ${domain}`,
      body: 'Mimore paused before completing this action.',
      threadId: threadIdStr,
      kind: 'approval_required',
      data: { approval_id: apr.approval_id },
    }).catch(() => {});
    return waitForApprovalDecision(apr.approval_id, { signal: abortController.signal });
  };

  try {
    await runDeskChatStreamLoop({
      messages,
      existingTabs,
      seedUrl,
      images: attachedImages,
      taskMode,
      isContinuation: groupedContinuation,
      emit,
      signal: abortController.signal,
      isAborted: () => explicitlyStopped || abortController.signal.aborted,
      ownerUserId: auth.user.id,
      browserProfileId: useE2BProfileForRun ? '' : savedBrowserProfileId,
      persistBrowserProfile: persistProfileForRun,
      signedInE2BActive: useE2BProfileForRun,
      ...(useE2BProfileForRun
        ? {
            createLiveSession: async () => {
              const e2bRes = await createE2BDeskSession({
                pausedSandboxId: pausedUserVmId,
                loadArchiveFallback: async () => {
                  const decrypted = await loadDecryptedProfileData(auth.user.id, { sql }).catch(() => null);
                  return decrypted?.archiveBuffer || null;
                },
                startUrl: effectiveIntentUrl || inferAuthenticatedSeedUrl(lastUserMsg) || 'about:blank',
                onNewSandboxId: async (newSid) => {
                  pausedUserVmId = newSid;
                  await upsertUserVm(auth.user.id, { sandboxId: newSid, status: 'running' }, { sql });
                },
              });
              if (e2bRes?.ok && e2bRes.session_id) {
                activeSessionProvider = 'e2b';
                await upsertUserVm(auth.user.id, { sandboxId: e2bRes.session_id, status: 'running' }, { sql }).catch(() => {});
                await upsertPersistedSessionState(e2bRes.session_id, {
                  ownerUserId: auth.user.id,
                  status: 'running',
                  currentUrl: effectiveIntentUrl || '',
                  sql,
                }).catch(() => {});
                await touchUserBrowserProfileLastUsed(auth.user.id, { sql }).catch(() => {});
              }
              return e2bRes;
            },
            sendCommands: (sid, cmds, opts) => sendE2BCommands(sid, cmds, opts),
            captureLiveSnapshot: (sid, opts) => captureE2BSnapshot(sid, opts),
            captureSessionScreenshot: (sid, opts) => captureE2BScreenshot(sid, opts),
            highlightAndAct: (sid, act, opts) => highlightAndActE2B(sid, act, opts),
            releaseLiveSessionFn: async (sid) => {
              await pauseAndRecordE2BVm(sid);
            },
          }
        : {}),
      requestWebActionApproval,
      onBrowserProfileUsed: async (pid) => {
        if (persistProfileForRun && !useE2BProfileForRun) {
          await upsertUserBrowserProfile(
            auth.user.id,
            { steelProfileId: pid, status: 'ready', touchLastUsed: true },
            { sql },
          );
        } else {
          await touchUserBrowserProfileLastUsed(auth.user.id, { sql });
        }
      },
      onBrowserProfileExpired: async () => {
        if (!useE2BProfileForRun) {
          await clearUserBrowserProfile(auth.user.id, { sql });
        }
      },
      onLiveSessionCreated: (sid) => {
        activeSessionId = sid;
        if (explicitlyStopped) {
          activeSessionId = '';
          if (activeSessionProvider === 'e2b') {
            pauseAndRecordE2BVm(sid).catch(() => {});
          } else {
            releaseLiveSession(sid, { ownerUserId: auth.user.id }).catch(() => {});
          }
        }
      },
      onChargeQuota: async (stepsCount = 1) => {
        if (!runKey || explicitlyStopped || abortController.signal.aborted) return false;
        return Boolean(
          await chargeCompletedDeskRunOnce(
            sql,
            auth.user.id,
            runKey,
            sanitizeThreadTitle('', lastUserMsg).slice(0, 120),
            tz,
            stepsCount,
            { isContinuation: groupedContinuation },
          ),
        );
      },
    });
  } catch (err) {
    console.error('[deskEngine] /desk/chat/stream fatal:', err?.message || err);
    emit('done', {
      reply_markdown: 'Desk hit an unexpected issue. Quota unchanged.',
      sources: [],
      steps_summary: [],
      task_mode: taskMode,
      error: true,
      quota_charged: false,
    });
  } finally {
    clearInterval(sseHeartbeatTimer);
    if (activeSessionId) {
      const sid = activeSessionId;
      activeSessionId = '';
      if (activeSessionProvider === 'e2b') {
        await pauseAndRecordE2BVm(sid).catch(() => {});
      } else {
        await releaseLiveSession(sid, { ownerUserId: auth.user.id }).catch(() => {});
      }
    }
    if (!res.writableEnded) {
      try {
        res.end();
      } catch {
        // ignore double close
      }
    }
  }
}
