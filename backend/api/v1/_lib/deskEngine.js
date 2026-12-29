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
  extractDomain,
  extractSearchQueryFromUrl,
  fetchCloudflareSnapshot,
  isSafePublicHttpUrl,
  isSearchEngineUrl,
} from './cloudflareBrowser.js';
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

async function callDeskJsonLlm({ systemPrompt, userPrompt, maxTokens = 650, temperature = 0.15, env = process.env, fetchImpl = fetch }) {
  const providers = getFastDeskProviders(env);
  if (providers.length === 0) {
    throw new Error('No AI provider keys configured.');
  }
  const errors = [];
  for (const p of providers) {
    try {
      if (p.kind === 'openai') {
        const resp = await fetchImpl(p.url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${p.apiKey}`,
          },
          signal: AbortSignal.timeout(p.timeoutMs),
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
          signal: AbortSignal.timeout(p.timeoutMs),
          body: JSON.stringify({
            system_instruction: { parts: [{ text: systemPrompt }] },
            contents: [{ role: 'user', parts: [{ text: userPrompt }] }],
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
        const text = data?.candidates?.[0]?.content?.parts?.find((part) => part?.text)?.text;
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

async function chargeCompletedDeskRunOnce(sql, userId, runId, goalPreview, timeZone, stepsUsed = 1) {
  const cleanRunId = String(runId || '').trim().slice(0, 80);
  if (!cleanRunId) return false;
  const reqId = `desk:${cleanRunId}`;
  const tz = normalizeTimezone(timeZone);
  const nowMs = Date.now();
  const localDate = formatLocalDate(nowMs, tz);
  const safeSteps = Math.max(1, Math.min(30, Number(stepsUsed) || 1));
  try {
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

const MAX_STREAM_VISITS = 5;
const STREAM_TURN_BUDGET_MS = 48000;
const LATEST_PAGE_MARKDOWN_CAP = 10000;
const EARLIER_PAGE_MARKDOWN_CAP = 2400;
const TOTAL_PROMPT_PAGES_CAP = 16500;

const DESK_STREAM_SYSTEM_PROMPT = `You are Desk, a calm, sharp, chat-first web browsing assistant inside Mimore.
You use a fast TWO-STAGE workflow:
- Stage 1 ("mode": "search"): Fast text web search API (returns title, url, snippet in ~400ms, zero CAPTCHA).
- Stage 2 ("mode": "browse"): Visit ONE actual destination page URL (e.g., GSMArena, Flipkart, Amazon, Wikipedia, official product/news article) via Cloudflare Browser Run (with HTTP Markdown fallback).

DECIDE BETWEEN:
1. "mode": "chat"
   - Use when no web lookup is needed, OR when SEARCH_RESULTS / VISITED_PAGES / conversation history already gives you enough facts to answer clearly.
   - Write a crisp, helpful, well-structured "reply_markdown" (short headings, bold key numbers/prices, bullet points) and grounded "sources": [{"title": "...", "url": "..."}].
2. "mode": "search"
   - ALWAYS use this FIRST when you need to discover URLs, check live prices, compare specs, or look up current news/facts!
   - NEVER use mode="browse" on duckduckgo.com, google.com/search, or bing.com/search (they trigger CAPTCHAs).
   - Provide a concise "query" and a calm "status_text" (e.g. "Searching for Moto Edge 60 vs Redmi Note 14 Pro…").
3. "mode": "browse"
   - Use ONLY on actual destination URLs (never search engines!) — typically URLs returned by SEARCH_RESULTS or VISITED_PAGES links — when snippets aren't already enough to answer or a visual preview helps.
   - Include a short "status_text" (e.g. "Reading Redmi Note 14 Pro specs…"). Never revisit a URL already in VISITED_URLS.
4. Optional "watch" (ONLY when user explicitly asks to watch/track/monitor a price or page change):
   - Return "mode": "chat" with a reassuring "reply_markdown" AND set "watch": { "url": "https://...", "condition": "...", "interval_minutes": 60 }.

SAFETY:
- Never instruct logins, checkouts, OTPs, payments, or private/local URLs.

Return ONLY valid JSON matching this schema:
{
  "mode": "chat | search | browse",
  "query": "short search query (required only when mode='search')",
  "status_text": "Short human status while searching or browsing",
  "url": "https://... (destination URL, required only when mode='browse')",
  "reply_markdown": "Conversational grounded markdown answer (required when mode='chat')",
  "sources": [{"title": "Source title", "url": "https://..."}],
  "watch": null
}`;

function normalizeSourcesList(rawSources, fallbackVisited = []) {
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
      if (out.length >= 6) break;
      pushIfValid(s?.title || s?.domain, s?.url);
    }
  }
  if (out.length === 0 && Array.isArray(fallbackVisited)) {
    for (const p of fallbackVisited) {
      if (out.length >= 6) break;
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
  return [...tabs, { id, title: cleanTitle, url: cleanUrl }].slice(-12);
}

/**
 * Core streaming agent loop (exported for deterministic unit testing).
 * Emits: step | frame | tab_update | handoff | done
 */
export async function runDeskChatStreamLoop({
  messages = [],
  existingTabs = [],
  seedUrl = '',
  emit,
  isAborted = () => false,
  callLlm = callDeskJsonLlm,
  fetchSnapshot = fetchCloudflareSnapshot,
  searchWeb = (q) => runFastWebSearch(q),
  onChargeQuota = async () => {},
  maxVisits = MAX_STREAM_VISITS,
  budgetMs = STREAM_TURN_BUDGET_MS,
  nowFn = () => Date.now(),
} = {}) {
  const startMs = nowFn();
  let stepCounter = 0;
  let visitedTabs = Array.isArray(existingTabs)
    ? existingTabs
        .filter((t) => isSafePublicHttpUrl(t?.url))
        .slice(-12)
        .map((t, i) => ({
          id: String(t?.id || `tab_prev_${i}`),
          title: String(t?.title || extractDomain(t.url)).slice(0, 100),
          url: String(t.url).split('#')[0],
        }))
    : [];
  const searchResults = [];
  const searchedQueries = new Set();
  const visitedPages = [];
  const visitedSet = new Set();
  const stepsSummary = [];
  let browseAttempts = 0;

  const emitStep = (statusText, url = '') => {
    stepCounter += 1;
    const entry = {
      step_id: stepCounter,
      status_text: String(statusText || 'Working…').slice(0, 100),
      ...(url ? { url } : {}),
    };
    stepsSummary.push(entry);
    emit('step', entry);
  };

  const runSearch = async (rawQuery, statusText) => {
    const cleanQuery = String(rawQuery || '').trim().slice(0, 200);
    if (!cleanQuery || searchedQueries.has(cleanQuery.toLowerCase())) {
      return { skipped: true };
    }
    searchedQueries.add(cleanQuery.toLowerCase());
    emitStep(statusText || `Searching for "${cleanQuery.slice(0, 48)}"…`);
    const hit = await searchWeb(cleanQuery);
    if (isAborted()) return { aborted: true };
    if (!hit || (!hit.summary && (!Array.isArray(hit.sources) || hit.sources.length === 0))) {
      return { error: `No quick search results found for "${cleanQuery}".` };
    }
    searchResults.push({
      query: cleanQuery,
      provider: hit.provider || 'search',
      summary: String(hit.summary || '').trim(),
      sources: Array.isArray(hit.sources) ? hit.sources.slice(0, 6) : [],
    });
    return { ok: true };
  };

  const visitUrl = async (targetUrl, statusText) => {
    const cleanUrl = String(targetUrl || '').trim().split('#')[0];
    // Never send search-engine result pages to Cloudflare Browser Run!
    if (isSearchEngineUrl(cleanUrl)) {
      const q = extractSearchQueryFromUrl(cleanUrl);
      return q ? runSearch(q, statusText) : { skipped: true };
    }
    if (!isSafePublicHttpUrl(cleanUrl) || visitedSet.has(cleanUrl.toLowerCase())) {
      return { skipped: true };
    }
    visitedSet.add(cleanUrl.toLowerCase());
    emitStep(statusText || `Opening ${extractDomain(cleanUrl)}…`, cleanUrl);

    // First destination visit can take a visual Cloudflare snapshot; subsequent reads inside
    // the 10.5s free-tier window automatically fall back to fast server-side HTTP Markdown.
    browseAttempts += 1;
    const snap = await fetchSnapshot(cleanUrl, { preferHttpIfRateLimited: true });
    if (isAborted()) return { aborted: true };

    if (snap.redirect_to_search && snap.search_query) {
      return runSearch(snap.search_query, statusText);
    }

    if (snap.needs_user_browser) {
      const handoffUrl = snap.fallback_url || cleanUrl;
      const reason = snap.reason || 'This page requires your browser (login, CAPTCHA, or human check).';
      visitedTabs = upsertVisitedTab(visitedTabs, handoffUrl, snap.title || extractDomain(handoffUrl));
      emit('tab_update', { tabs: visitedTabs });
      if (snap.screenshot_base64) {
        emit('frame', {
          url: snap.url || handoffUrl,
          title: snap.title || extractDomain(handoffUrl),
          screenshot_base64: snap.screenshot_base64,
        });
      }
      emit('handoff', { reason, url: handoffUrl });
      emit('done', {
        reply_markdown: '',
        sources: [],
        steps_summary: stepsSummary,
        handoff: { reason, url: handoffUrl },
        error: false,
        quota_charged: false,
      });
      return { terminated: true };
    }

    if (!snap.ok) {
      return {
        error: snap.error || `Couldn't load ${extractDomain(cleanUrl)} right now.`,
      };
    }

    const finalUrl = snap.url || cleanUrl;
    const finalTitle = snap.title || extractDomain(finalUrl);
    visitedSet.add(finalUrl.split('#')[0].toLowerCase());
    visitedTabs = upsertVisitedTab(visitedTabs, finalUrl, finalTitle);
    emit('tab_update', { tabs: visitedTabs });
    if (snap.screenshot_base64) {
      emit('frame', {
        url: finalUrl,
        title: finalTitle,
        screenshot_base64: snap.screenshot_base64,
      });
    }
    visitedPages.push({
      url: finalUrl,
      title: finalTitle,
      markdown: snap.markdown || '',
      links: Array.isArray(snap.links) ? snap.links : [],
      source: snap.source || 'cloudflare',
    });
    return { ok: true };
  };

  emitStep('Thinking…');

  // Optional direct seed URL from caller.
  if (seedUrl && isSafePublicHttpUrl(seedUrl) && visitedPages.length < maxVisits) {
    const seeded = await visitUrl(seedUrl, `Opening ${extractDomain(seedUrl)}…`);
    if (seeded.aborted || seeded.terminated) return;
    if (seeded.error && visitedPages.length === 0 && searchResults.length === 0) {
      emitStep(seeded.error, seedUrl);
      emit('done', {
        reply_markdown: seeded.error,
        sources: [],
        steps_summary: stepsSummary,
        error: true,
        quota_charged: false,
      });
      return;
    }
  }

  let lastBrowseError = null;
  let forceNextChat = false;
  // Allow up to maxVisits + 1 actions (search/browse) + 1 final synthesis call.
  for (let round = 0; round <= maxVisits + 1; round++) {
    if (isAborted()) return;

    const elapsedMs = nowFn() - startMs;
    const forceAnswer =
      forceNextChat ||
      visitedPages.length >= maxVisits ||
      browseAttempts >= maxVisits ||
      searchResults.length + visitedPages.length >= maxVisits + 2 ||
      elapsedMs >= budgetMs - 9000;
    forceNextChat = false;

    let llmRes;
    try {
      const userPrompt = buildStreamPromptContext({
        messages,
        searchResults,
        visitedPages,
        visitedTabs,
        forceAnswer,
      });
      llmRes = await callLlm({
        systemPrompt: DESK_STREAM_SYSTEM_PROMPT,
        userPrompt,
        maxTokens: 900,
        temperature: 0.2,
      });
    } catch (err) {
      console.error('[deskEngine] /desk/chat/stream LLM error:', err?.message || err);
      const hasEvidence = visitedPages.length > 0 || searchResults.length > 0;
      const msg = hasEvidence
        ? `I gathered ${visitedPages.length + searchResults.length} sources, but hit an AI timeout summarizing the results. Tap any link above to inspect directly.`
        : (lastBrowseError || 'Desk is temporarily unavailable right now. Quota unchanged.');
      emit('done', {
        reply_markdown: msg,
        sources: normalizeSourcesList([], visitedPages.length > 0 ? visitedPages : searchResults.flatMap((s) => s.sources || [])),
        steps_summary: stepsSummary,
        error: !hasEvidence,
        quota_charged: false,
      });
      return;
    }

    if (isAborted()) return;

    const decision = normalizeDeskStreamDecision(llmRes.parsed, {
      visitedPages,
      searchResults,
      forceChat: forceAnswer,
    });

    if (decision.mode === 'chat') {
      const hasEvidence = visitedPages.length > 0 || searchResults.length > 0;
      const reply = decision.reply_markdown
        || (!hasEvidence && lastBrowseError ? lastBrowseError : 'Done.');
      const isFailureOnly = !hasEvidence && Boolean(lastBrowseError) && !decision.reply_markdown;
      let charged = false;
      if (!isFailureOnly && reply.trim()) {
        charged = Boolean(await onChargeQuota(Math.max(1, stepsSummary.length)));
      }
      emit('done', {
        reply_markdown: reply,
        sources: decision.sources,
        steps_summary: stepsSummary,
        ...(decision.watch ? { watch: decision.watch } : {}),
        error: isFailureOnly,
        quota_charged: charged,
      });
      return;
    }

    if (decision.mode === 'search') {
      const outcome = await runSearch(decision.query, decision.status_text);
      if (outcome.aborted) return;
      if (outcome.skipped) {
        forceNextChat = true;
      } else if (outcome.error) {
        lastBrowseError = outcome.error;
      }
      continue;
    }

    // Browse requested — guard against duplicate loops.
    const nextKey = decision.url.split('#')[0].toLowerCase();
    if (visitedSet.has(nextKey)) {
      const candidateLinks = [
        ...visitedPages.flatMap((p) => p.links || []),
        ...searchResults.flatMap((s) => (s.sources || []).map((src) => ({ title: src.title, url: src.url }))),
      ];
      const fallbackLink = candidateLinks.find(
        (l) => isSafePublicHttpUrl(l?.url) && !isSearchEngineUrl(l?.url) && !visitedSet.has(l.url.split('#')[0].toLowerCase()),
      );
      if (!fallbackLink) {
        forceNextChat = true;
        continue;
      }
      const outcome = await visitUrl(fallbackLink.url, decision.status_text || `Reading ${extractDomain(fallbackLink.url)}…`);
      if (outcome.aborted || outcome.terminated) return;
      if (outcome.error) lastBrowseError = outcome.error;
      continue;
    }

    const outcome = await visitUrl(decision.url, decision.status_text);
    if (outcome.aborted || outcome.terminated) return;
    if (outcome.error) {
      lastBrowseError = outcome.error;
      emitStep(outcome.error, decision.url);
      if (visitedPages.length === 0 && searchResults.length === 0) {
        emit('done', {
          reply_markdown: outcome.error,
          sources: [],
          steps_summary: stepsSummary,
          error: true,
          quota_charged: false,
        });
        return;
      }
    }
  }

  // Graceful wrap-up if loop exited without chat completion.
  const fallbackEvidence = visitedPages.length > 0 ? visitedPages : searchResults.flatMap((s) => s.sources || []);
  const fallbackReply = visitedPages.length > 0
    ? `I browsed ${visitedPages.map((p) => p.title || extractDomain(p.url)).join(', ')}. Tap any source below to inspect it directly.`
    : (searchResults[0]?.summary || lastBrowseError || 'Couldn’t complete browsing this request. Please try again.');
  emit('done', {
    reply_markdown: fallbackReply,
    sources: normalizeSourcesList([], fallbackEvidence),
    steps_summary: stepsSummary,
    error: fallbackEvidence.length === 0,
    quota_charged: false,
  });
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
  const seedUrl = String(body.seedUrl || body.seed_url || '').trim().slice(0, 1000);
  const existingTabs = Array.isArray(body.existingTabs || body.tabs) ? (body.existingTabs || body.tabs).slice(-12) : [];
  const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
  const lastUserMsg = [...messages].reverse().find((m) => String(m?.role || '').toLowerCase() === 'user')?.content || '';

  const sql = getNeonSql();
  const quota = await checkQuotaForNewDeskRun(sql, auth.user.id, turnId ? `turn_${turnId}` : '', tz);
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

  let aborted = false;
  res.on('close', () => {
    if (!res.writableEnded) {
      aborted = true;
    }
  });

  res.statusCode = 200;
  res.setHeader('Content-Type', 'text/event-stream; charset=utf-8');
  res.setHeader('Cache-Control', 'no-cache, no-transform');
  res.setHeader('Connection', 'keep-alive');
  res.setHeader('X-Accel-Buffering', 'no');
  if (typeof res.flushHeaders === 'function') res.flushHeaders();

  const emit = (eventName, payload) => {
    if (aborted || res.writableEnded) return;
    try {
      res.write(`event: ${eventName}\ndata: ${JSON.stringify(payload)}\n\n`);
    } catch {
      aborted = true;
    }
  };

  try {
    await runDeskChatStreamLoop({
      messages,
      existingTabs,
      seedUrl,
      emit,
      isAborted: () => aborted || res.writableEnded,
      onChargeQuota: async (stepsCount = 1) => {
        if (!turnId) return false;
        return Boolean(
          await chargeCompletedDeskRunOnce(sql, auth.user.id, `turn_${turnId}`, String(lastUserMsg).slice(0, 120), tz, stepsCount),
        );
      },
    });
  } catch (err) {
    console.error('[deskEngine] /desk/chat/stream fatal:', err?.message || err);
    emit('done', {
      reply_markdown: 'Desk hit an unexpected issue. Quota unchanged.',
      sources: [],
      steps_summary: [],
      error: true,
      quota_charged: false,
    });
  } finally {
    if (!res.writableEnded) {
      try {
        res.end();
      } catch {
        // ignore double close
      }
    }
  }
}
