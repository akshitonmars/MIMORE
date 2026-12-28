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
import { getNeonSql, verifyNeonUser } from './neon.js';
import { parseFirstJsonObject } from './providerRouter.js';
import { formatLocalDate, limitsForPlan, normalizeTimezone } from './usagePolicy.js';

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

async function chargeCompletedDeskRunOnce(sql, userId, runId, goalPreview, timeZone) {
  const cleanRunId = String(runId || '').trim().slice(0, 80);
  if (!cleanRunId) return null;
  const reqId = `desk:${cleanRunId}`;
  const tz = normalizeTimezone(timeZone);
  const nowMs = Date.now();
  const localDate = formatLocalDate(nowMs, tz);
  try {
    await sql`
      INSERT INTO public.task_usage_events (
        user_id, client_request_id, goal_preview, local_date, timezone, status, steps_used, max_steps, started_at, finished_at
      )
      VALUES (
        ${userId}::uuid, ${reqId}, ${String(goalPreview || 'Desk run').slice(0, 120)},
        ${localDate}::date, ${tz}, 'completed', 1, 15, now(), now()
      )
      ON CONFLICT (client_request_id) DO NOTHING
    `;
    return true;
  } catch (err) {
    console.warn('[deskEngine] idempotent charge skipped:', err?.message || err);
    return false;
  }
}

async function checkQuotaForNewDeskRun(sql, userId, runId, timeZone) {
  const cleanRunId = String(runId || '').trim().slice(0, 80);
  const tz = normalizeTimezone(timeZone);
  const localDate = formatLocalDate(Date.now(), tz);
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
    const [cntRow] = await sql`
      SELECT COUNT(*)::int AS used
      FROM public.task_usage_events
      WHERE user_id = ${userId}::uuid
        AND local_date = ${localDate}::date
        AND status NOT IN ('failed', 'cancelled')
    `;
    const used = Number(cntRow?.used || 0);
    if (used >= limits.dailyLimit) {
      return {
        allowed: false,
        used,
        limit: limits.dailyLimit,
        tier: limits.plan,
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
