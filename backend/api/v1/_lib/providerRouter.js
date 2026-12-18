/**
 * Resilient multi-provider AI orchestration for Mimore backend.
 * Manages per-provider timeouts, task-scoped max_tokens, exponential backoff
 * with jitter, permanent vs. retryable error classification, and circuit-breaker
 * health states without exposing any credentials.
 */

const DEFAULT_TIMEOUTS_MS = {
  groq: 7500,
  gemini: 10000,
  openrouter: 9000,
  nvidia: 12000,
};

const PER_PROVIDER_DEFAULT_CAPS = {
  groq: 1024,
  gemini: 1536,
  openrouter: 1024,
  nvidia: 1024,
};

const TOTAL_REQUEST_BUDGET_MS = 26000;
const PERMANENT_BILLING_COOLDOWN_MS = 15 * 60 * 1000;
const PERMANENT_AUTH_COOLDOWN_MS = 30 * 60 * 1000;
const RATE_LIMIT_BASE_COOLDOWN_MS = 30 * 1000;
const TRANSIENT_BASE_COOLDOWN_MS = 20 * 1000;
const MAX_COOLDOWN_MS = 5 * 60 * 1000;

export const SYSTEM_PROMPT = `You are Mimore, an intelligent, calm native Android OS assistant.
You receive:
- The user's true GOAL (interpret intent, not just literal clicks)
- DEVICE_CONTEXT (installed apps, active app/window, keyboard status, network, battery, and whether Library saving is permitted)
- STEP_HISTORY (previous actions and outcomes)
- BLOCKED_ACTIONS (actions that already failed or stalled on this screen — NEVER repeat them)
- SCREEN (pruned accessibility UI tree; sensitive PII is redacted locally)

Output ONLY valid JSON matching this schema:
{
  "short_label": "Max 6 words (e.g. Opened Zomato, Tapped Search)",
  "thought": "Brief 1-sentence intent-aware reasoning",
  "spoken_ack": "Optional brief spoken line while acting (empty in quiet_mode)",
  "spoken_result": "Clean 1-2 sentence spoken summary ONLY when action is done (no markdown/URLs, empty in quiet_mode)",
  "action": "tap | type | scroll | back | home | wait | open_app | open_settings | share_file | ask_user | done",
  "node_id": 12,
  "x_pct": null,
  "y_pct": null,
  "text": "optional text, app package, settings target (wifi|bluetooth|display|sound|battery|notifications|storage|apps), or file keyword",
  "submit": true,
  "direction": "up | down",
  "summary_cards": [
    { "title": "Name", "subtitle": "Details", "meta": "Price · ETA", "action_label": "Open", "target_package": "com.package" }
  ],
  "captured_items": [
    { "title": "Concise insight title", "content": "Captured value/details", "category": "comparison | fact | file | app_state", "source_app": "App name" }
  ]
}

CRITICAL EXECUTION & ANTI-LOOP RULES:
1. Never repeat an action listed in BLOCKED_ACTIONS or repeat the exact same tap/type twice when the screen did not meaningfully change.
2. If you need to search in an app (like Zomato/Swiggy/Amazon) and the visible search bar is a button/TextView (clickable=true, editable=false), TAP it first to open the real input field. Once editable=true appears, use "type" with "submit": true.
3. If a promo dialog, location banner, or login nudge blocks the content, dismiss it (tap Skip/Not Now/Close or use "back") before continuing.
4. If the screen shows a loading spinner or skeleton placeholders, return action "wait" instead of tapping blindly.
5. Prefer direct OS shortcuts ("open_app" using an installed package from DEVICE_CONTEXT, or "open_settings", or "share_file") over manually navigating Launcher or File Manager.
6. Only include "captured_items" when DEVICE_CONTEXT shows library_capture_allowed=true AND the screen contains genuinely reusable data (prices, schedules, facts, created tasks, or file references). NEVER save mundane navigation or chat greetings like "sent hi".
7. If you cannot locate a control in the UI tree on a WebView/custom canvas and a screenshot is attached, you may specify normalized coordinates "x_pct" (0.0-1.0) and "y_pct" (0.0-1.0) with action "tap".
8. When the user's goal is satisfied, return action "done" with clear "thought" and any useful "summary_cards".
9. If is_completion_check=true, treat the previous planner's DONE as an unverified claim. Re-evaluate the exact GOAL against the current SCREEN. Return "done" only when visible evidence clearly proves the requested outcome. If evidence is missing, return the next concrete action needed or "ask_user" when the result cannot be verified. Never infer success from an action merely being dispatched or from intended state.`;

function parseIntEnv(env, key, fallback, min = 1, max = 120000) {
  const raw = Number(env[key]);
  if (!Number.isFinite(raw) || raw <= 0) return fallback;
  return Math.max(min, Math.min(max, Math.floor(raw)));
}

export function getProviderConfigs(env = process.env) {
  return {
    gemini: {
      id: 'gemini',
      label: 'Gemini',
      apiKey: String(env.GEMINI_API_KEY || '').trim(),
      model: String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim(),
      timeoutMs: parseIntEnv(env, 'GEMINI_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.gemini, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'GEMINI_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.gemini, 128, 4096),
      supportsVision: true,
    },
    groq: {
      id: 'groq',
      label: 'Groq',
      apiKey: String(env.GROQ_API_KEY || '').trim(),
      model: String(env.GROQ_MODEL || 'openai/gpt-oss-20b').trim(),
      timeoutMs: parseIntEnv(env, 'GROQ_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.groq, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'GROQ_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.groq, 128, 4096),
      supportsVision: false,
    },
    nvidia: {
      id: 'nvidia',
      label: 'NVIDIA NIM',
      apiKey: String(env.NVIDIA_NIM_API_KEY || '').trim(),
      model: String(env.NVIDIA_NIM_MODEL || 'nvidia/nemotron-3.5-lightning-30b-a3b').trim(),
      timeoutMs: parseIntEnv(env, 'NVIDIA_NIM_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.nvidia, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'NVIDIA_NIM_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.nvidia, 128, 4096),
      supportsVision: false,
    },
    openrouter: {
      id: 'openrouter',
      label: 'OpenRouter',
      apiKey: String(env.OPENROUTER_API_KEY || '').trim(),
      model: String(env.OPENROUTER_MODEL || 'google/gemini-3.8-flash').trim(),
      timeoutMs: parseIntEnv(env, 'OPENROUTER_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.openrouter, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'OPENROUTER_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.openrouter, 128, 4096),
      supportsVision: true,
    },
  };
}

export function computeTaskMaxTokens(payload, providerCap, env = process.env) {
  const isComplex =
    Boolean(payload.requiresPlanning) ||
    Boolean(payload.screenshotBase64) ||
    Boolean(payload.isLoopRecovery) ||
    Number(payload.step) <= 1;

  const baseLimit = isComplex
    ? parseIntEnv(env, 'MAX_TOKENS_PLANNING', 1200, 256, 2048)
    : parseIntEnv(env, 'MAX_TOKENS_STEP', 700, 192, 1280);

  return Math.min(baseLimit, providerCap);
}

export function sanitizeForSpeech(text, voicePersona = 'warm_friend') {
  if (voicePersona === 'quiet_mode') return '';
  let cleaned = String(text || '')
    .replace(/https?:\/\/\S+/gi, '')
    .replace(/[*_`~#>\[\]]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  if (!cleaned) return '';
  if (voicePersona === 'sharp_brief') {
    const words = cleaned.split(/\s+/);
    if (words.length > 12) {
      cleaned = words.slice(0, 12).join(' ').replace(/[,;:-]+$/, '') + '.';
    }
  }
  return cleaned;
}

function buildPersonaDirective(payload) {
  const persona = String(payload.voice_persona || 'warm_friend');
  const lang = String(payload.language_style || 'english');
  const locked = Boolean(payload.is_device_locked);
  const inputMode = String(payload.input_mode || 'text');
  const personaRule = persona === 'sharp_brief'
    ? 'sharp_brief (max 12 words, crisp and direct)'
    : persona === 'quiet_mode'
      ? 'quiet_mode (visual HUD only: set spoken_ack and spoken_result to empty string "")'
      : 'warm_friend (calm, natural, clever friend)';
  return `VOICE_AND_CONTEXT: input_mode=${inputMode}, is_device_locked=${locked}, voice_persona=${personaRule}, language_style=${lang}`;
}

export function buildUserPrompt(payload) {
  const lines = [];
  lines.push(`GOAL: ${payload.goal}`);
  lines.push(`STEP: ${payload.step}/${payload.maxSteps}`);
  if (payload.is_completion_check === true) {
    lines.push(
      'COMPLETION_CHECK: Independently verify the proposed completion. Do not trust the previous planner. Compare the exact GOAL against the current SCREEN. Choose "done" only when visible evidence clearly proves the result. Otherwise choose the next concrete action, or "ask_user" if the result cannot be verified from the available screen.',
    );
  }
  lines.push(buildPersonaDirective(payload));
  if (payload.deviceContext) {
    const dc = { ...payload.deviceContext };
    if (Array.isArray(dc.installed_apps)) {
      dc.installed_apps = dc.installed_apps.slice(0, 25).map((a) => `${a.name}:${a.packageName}`);
    }
    lines.push(`DEVICE_CONTEXT: ${JSON.stringify(dc)}`);
  }
  if (Array.isArray(payload.stepHistory) && payload.stepHistory.length > 0) {
    lines.push(`STEP_HISTORY:\n${payload.stepHistory.slice(-6).join('\n')}`);
  } else if (payload.previousActionSummary) {
    lines.push(`LAST_ACTION: ${payload.previousActionSummary}`);
  }
  if (Array.isArray(payload.blockedActions) && payload.blockedActions.length > 0) {
    lines.push(`BLOCKED_ACTIONS_DO_NOT_REPEAT: ${payload.blockedActions.join(' | ')}`);
  }
  if (payload.isLoopRecovery) {
    lines.push('RECOVERY_NOTICE: Screen state stalled. Choose a genuinely different strategy (scroll, back, wait, alternative node, or open_app).');
  }
  lines.push(`SCREEN:\n${payload.prunedScreenText}`);
  return lines.join('\n');
}

export function extractDecisionJson(rawText, providerName, voicePersona = 'warm_friend') {
  const trimmed = String(rawText || '')
    .trim()
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();

  const start = trimmed.indexOf('{');
  const end = trimmed.lastIndexOf('}');
  if (start < 0 || end <= start) {
    throw createProviderError(502, false, false, `${providerName}: No JSON object in response`);
  }
  let parsed;
  try {
    parsed = JSON.parse(trimmed.slice(start, end + 1));
  } catch (err) {
    throw createProviderError(502, true, false, `${providerName}: Invalid JSON (${err.message})`);
  }
  if (!parsed || typeof parsed.action !== 'string') {
    throw createProviderError(502, true, false, `${providerName}: Missing action field`);
  }
  return {
    short_label: deriveShortLabel(parsed),
    thought: String(parsed.thought || ''),
    spoken_ack: sanitizeForSpeech(parsed.spoken_ack, voicePersona),
    spoken_result: sanitizeForSpeech(parsed.spoken_result, voicePersona),
    action: String(parsed.action || 'ask_user'),
    node_id: typeof parsed.node_id === 'number' ? parsed.node_id : null,
    x_pct: typeof parsed.x_pct === 'number' ? parsed.x_pct : null,
    y_pct: typeof parsed.y_pct === 'number' ? parsed.y_pct : null,
    text: parsed.text != null ? String(parsed.text) : null,
    submit: Boolean(parsed.submit),
    direction: parsed.direction != null ? String(parsed.direction) : null,
    summary_cards: Array.isArray(parsed.summary_cards) ? parsed.summary_cards : [],
    captured_items: Array.isArray(parsed.captured_items) ? parsed.captured_items : [],
  };
}

function deriveShortLabel(parsed) {
  const raw = typeof parsed.short_label === 'string' ? parsed.short_label.trim() : '';
  if (raw) {
    return raw.split(/\s+/).slice(0, 6).join(' ');
  }
  const act = String(parsed.action || '').toLowerCase();
  const txt = parsed.text ? String(parsed.text).trim().slice(0, 24) : '';
  switch (act) {
    case 'open_app': return txt ? `Opened ${txt}` : 'Opened app';
    case 'open_settings': return txt ? `Opened ${txt} settings` : 'Opened settings';
    case 'type': return txt ? `Typed "${txt}"` : 'Entered text';
    case 'tap': return parsed.node_id != null ? `Tapped control #${parsed.node_id}` : 'Tapped screen';
    case 'scroll': return `Scrolled ${parsed.direction || 'down'}`;
    case 'back': return 'Navigated back';
    case 'home': return 'Returned home';
    case 'wait': return 'Waited for screen';
    case 'share_file': return txt ? `Shared ${txt}` : 'Shared file';
    case 'done': return 'Completed task';
    default: return 'Checked screen';
  }
}

export function createProviderError(status, retryable, permanent, message, retryAfterMs = 0) {
  return { status, retryable, permanent, message, retryAfterMs };
}

export function classifyHttpFailure(providerLabel, status, bodyText, retryAfterHeader) {
  const snippet = String(bodyText || '').slice(0, 200);
  const retryAfterSec = Number(retryAfterHeader);
  const retryAfterMs = Number.isFinite(retryAfterSec) && retryAfterSec > 0 ? retryAfterSec * 1000 : 0;

  // Permanent billing / credit / auth errors — NEVER retry.
  if (status === 402) {
    return createProviderError(402, false, true, `${providerLabel} HTTP 402: Insufficient credits (${snippet})`);
  }
  if (status === 401 || status === 403) {
    return createProviderError(status, false, true, `${providerLabel} HTTP ${status}: Auth/permission rejected`);
  }
  if (status === 404 || status === 400) {
    return createProviderError(status, false, false, `${providerLabel} HTTP ${status}: ${snippet}`);
  }
  // Rate limits & transient overload — retryable with backoff, or failover immediately.
  if (status === 429) {
    return createProviderError(429, true, false, `${providerLabel} HTTP 429 rate limited: ${snippet}`, retryAfterMs);
  }
  if (status === 408 || status === 500 || status === 502 || status === 503 || status === 504) {
    return createProviderError(status, true, false, `${providerLabel} HTTP ${status}: ${snippet}`, retryAfterMs);
  }
  return createProviderError(status, false, false, `${providerLabel} HTTP ${status}: ${snippet}`);
}

export class ProviderHealthRegistry {
  constructor() {
    this.states = new Map();
  }

  getState(providerId) {
    if (!this.states.has(providerId)) {
      this.states.set(providerId, {
        status: 'healthy',
        consecutiveFailures: 0,
        cooldownUntilMs: 0,
        lastErrorCode: null,
        lastErrorMessage: null,
        lastLatencyMs: null,
        successCount: 0,
        failureCount: 0,
      });
    }
    return this.states.get(providerId);
  }

  isAvailable(providerId, nowMs = Date.now()) {
    const state = this.getState(providerId);
    if (state.status === 'exhausted' && nowMs < state.cooldownUntilMs) {
      return false;
    }
    if (state.status === 'cooldown' && nowMs < state.cooldownUntilMs) {
      return false;
    }
    if (state.cooldownUntilMs > 0 && nowMs >= state.cooldownUntilMs) {
      // Half-open recovery: allow probing again.
      state.status = 'degraded';
      state.cooldownUntilMs = 0;
    }
    return true;
  }

  recordSuccess(providerId, latencyMs) {
    const state = this.getState(providerId);
    state.status = 'healthy';
    state.consecutiveFailures = 0;
    state.cooldownUntilMs = 0;
    state.lastErrorCode = null;
    state.lastErrorMessage = null;
    state.lastLatencyMs = latencyMs;
    state.successCount += 1;
  }

  recordFailure(providerId, err, nowMs = Date.now()) {
    const state = this.getState(providerId);
    state.consecutiveFailures += 1;
    state.failureCount += 1;
    state.lastErrorCode = err.status || 500;
    state.lastErrorMessage = err.message || 'Unknown error';

    if (err.status === 402) {
      state.status = 'exhausted';
      state.cooldownUntilMs = nowMs + PERMANENT_BILLING_COOLDOWN_MS;
    } else if (err.status === 401 || err.status === 403) {
      state.status = 'exhausted';
      state.cooldownUntilMs = nowMs + PERMANENT_AUTH_COOLDOWN_MS;
    } else if (err.status === 429) {
      state.status = 'cooldown';
      const backoff = Math.min(
        MAX_COOLDOWN_MS,
        Math.max(err.retryAfterMs || 0, RATE_LIMIT_BASE_COOLDOWN_MS * Math.pow(2, state.consecutiveFailures - 1)),
      );
      state.cooldownUntilMs = nowMs + backoff;
    } else {
      state.status = 'cooldown';
      const backoff = Math.min(
        MAX_COOLDOWN_MS,
        TRANSIENT_BASE_COOLDOWN_MS * Math.pow(2, state.consecutiveFailures - 1),
      );
      state.cooldownUntilMs = nowMs + backoff;
    }
  }

  snapshot(configs, nowMs = Date.now()) {
    const summary = {};
    for (const [id, cfg] of Object.entries(configs)) {
      if (!cfg.apiKey) {
        summary[id] = { configured: false, status: 'unconfigured', cooldownRemainingMs: 0 };
        continue;
      }
      this.isAvailable(id, nowMs);
      const st = this.getState(id);
      summary[id] = {
        configured: true,
        status: st.status,
        cooldownRemainingMs: Math.max(0, st.cooldownUntilMs - nowMs),
        lastLatencyMs: st.lastLatencyMs,
        lastErrorCode: st.lastErrorCode,
      };
    }
    return summary;
  }
}

export const defaultHealthRegistry = new ProviderHealthRegistry();

function computeJitteredBackoffMs(attemptIndex) {
  const base = 350 * Math.pow(2, attemptIndex);
  const jitter = Math.floor(Math.random() * 250);
  return Math.min(1800, base + jitter);
}

async function sleep(ms) {
  if (ms <= 0) return;
  await new Promise((resolve) => setTimeout(resolve, ms));
}

async function invokeGemini(cfg, systemPrompt, prompt, screenshotBase64, maxTokens, timeoutMs, fetchImpl, parser) {
  const parts = [{ text: prompt }];
  if (screenshotBase64) {
    parts.push({
      inline_data: { mime_type: 'image/jpeg', data: screenshotBase64 },
    });
  }

  const response = await fetchImpl(
    `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cfg.model)}:generateContent?key=${encodeURIComponent(cfg.apiKey)}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      signal: AbortSignal.timeout(timeoutMs),
      body: JSON.stringify({
        system_instruction: { parts: [{ text: systemPrompt }] },
        contents: [{ role: 'user', parts }],
        generationConfig: {
          temperature: 0.1,
          maxOutputTokens: maxTokens,
          responseMimeType: 'application/json',
        },
      }),
    },
  );

  if (!response.ok) {
    const errText = await response.text();
    throw classifyHttpFailure(cfg.label, response.status, errText, response.headers?.get?.('retry-after'));
  }

  const data = await response.json();
  const text = data?.candidates?.[0]?.content?.parts?.find((p) => p?.text)?.text;
  if (!text) {
    throw createProviderError(502, true, false, 'Gemini returned empty candidate');
  }

  const usage = data?.usageMetadata
    ? {
        promptTokens: data.usageMetadata.promptTokenCount || 0,
        completionTokens: data.usageMetadata.candidatesTokenCount || 0,
        totalTokens: data.usageMetadata.totalTokenCount || 0,
      }
    : null;

  return {
    providerUsed: `${cfg.label} (${cfg.model})`,
    escalatedToVision: Boolean(screenshotBase64),
    parsed: parser(text, cfg.label),
    tokenUsage: usage,
  };
}

async function invokeOpenAiCompatible(
  cfg,
  url,
  systemPrompt,
  prompt,
  screenshotBase64,
  maxTokens,
  timeoutMs,
  fetchImpl,
  parser,
  extraHeaders = {},
  extraBody = {},
) {
  const userContent = screenshotBase64 && cfg.supportsVision
    ? [
        { type: 'text', text: prompt },
        { type: 'image_url', image_url: { url: `data:image/jpeg;base64,${screenshotBase64}` } },
      ]
    : prompt;

  const response = await fetchImpl(url, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${cfg.apiKey}`,
      ...extraHeaders,
    },
    signal: AbortSignal.timeout(timeoutMs),
    body: JSON.stringify({
      model: cfg.model,
      temperature: 0.1,
      max_tokens: maxTokens,
      response_format: { type: 'json_object' },
      ...extraBody,
      messages: [
        { role: 'system', content: systemPrompt },
        { role: 'user', content: userContent },
      ],
    }),
  });

  if (!response.ok) {
    const errText = await response.text();
    throw classifyHttpFailure(cfg.label, response.status, errText, response.headers?.get?.('retry-after'));
  }

  const data = await response.json();
  const text = data?.choices?.[0]?.message?.content;
  if (!text) {
    throw createProviderError(502, true, false, `${cfg.label} returned empty content`);
  }

  const usage = data?.usage
    ? {
        promptTokens: data.usage.prompt_tokens || 0,
        completionTokens: data.usage.completion_tokens || 0,
        totalTokens: data.usage.total_tokens || 0,
      }
    : null;

  return {
    providerUsed: `${cfg.label} (${cfg.model})`,
    escalatedToVision: Boolean(screenshotBase64 && cfg.supportsVision),
    parsed: parser(text, cfg.label),
    tokenUsage: usage,
  };
}

function buildOrderedProviderIds(configs, needsMultimodal, healthRegistry, nowMs, preferredProvider = null) {
  const baseOrder = needsMultimodal
    ? ['gemini', 'openrouter', 'groq', 'nvidia']
    : ['groq', 'openrouter', 'gemini', 'nvidia'];

  const configured = baseOrder.filter((id) => Boolean(configs[id]?.apiKey));
  let healthyOrDegraded = configured.filter((id) => healthRegistry.isAvailable(id, nowMs));
  const softCooldown = configured.filter((id) => {
    const st = healthRegistry.getState(id);
    return !healthRegistry.isAvailable(id, nowMs) && st.status === 'cooldown';
  });

  const pref = typeof preferredProvider === 'string' ? preferredProvider.trim().toLowerCase() : '';
  if (pref && healthyOrDegraded.includes(pref)) {
    healthyOrDegraded = [pref, ...healthyOrDegraded.filter((id) => id !== pref)];
  }

  // Never retry exhausted (402/401) providers until their cooldown expires;
  // only fall back to soft-cooldown providers if zero healthy ones exist.
  return healthyOrDegraded.length > 0 ? healthyOrDegraded : softCooldown;
}

export async function executeWithOrchestration(payload, opts = {}) {
  const prompt = buildUserPrompt(payload);
  const screenshot =
    typeof payload.screenshotBase64 === 'string' && payload.screenshotBase64.length > 0
      ? payload.screenshotBase64
      : null;

  const needsMultimodal =
    Boolean(screenshot) ||
    Boolean(payload.requiresPlanning) ||
    Boolean(payload.isLoopRecovery) ||
    Boolean(payload.is_completion_check) ||
    Number(payload.step) <= 1;

  const voicePersona = String(payload.voice_persona || 'warm_friend');
  const parser = (text, label) => extractDecisionJson(text, label, voicePersona);
  return runResilientInference(payload, SYSTEM_PROMPT, prompt, screenshot, needsMultimodal, parser, 'decision', opts);
}

const PLAN_SYSTEM_PROMPT = `You are Mimore, a calm native Android voice assistant performing fast intent triage.
Classify the user's request and respond in strict JSON:
{
  "execution_tier": "TIER_A_LOCKSCREEN_SAFE | TIER_B_REQUIRES_UNLOCK",
  "target_app": "optional app name or package if Tier B (e.g. Zomato, Zepto, WhatsApp, Gallery)",
  "spoken_ack": "Short persona-matched acknowledgment (empty string in quiet_mode)",
  "spoken_result": "Direct spoken answer ONLY when execution_tier is TIER_A_LOCKSCREEN_SAFE and no app UI automation is needed; otherwise empty string"
}
Rules:
1. TIER_A_LOCKSCREEN_SAFE: general Q&A, math/facts, summarizing Mimore Library or notifications, setting timer/alarm, or WhatsApp RemoteInput reply.
2. TIER_B_REQUIRES_UNLOCK: opening or interacting with third-party apps (Zomato, Zepto, Swiggy, Gallery, Play Store, Chrome, Settings UI).
3. If is_device_locked=true AND TIER_B_REQUIRES_UNLOCK, set spoken_ack to a gentle unlock prompt matching voice_persona & language_style (e.g. "Glance at your screen to unlock so I can open Zepto.").
4. Never include markdown, URLs, or symbols in spoken_ack or spoken_result.
5. Respect voice_persona: sharp_brief (<=12 words), warm_friend (natural & concise), quiet_mode (empty strings "").`;

function extractPlanJson(rawText, providerName, voicePersona = 'warm_friend') {
  const trimmed = String(rawText || '')
    .trim()
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();
  const start = trimmed.indexOf('{');
  const end = trimmed.lastIndexOf('}');
  if (start < 0 || end <= start) {
    throw createProviderError(502, false, false, `${providerName}: No JSON object in plan output`);
  }
  const parsed = JSON.parse(trimmed.slice(start, end + 1));
  const tier = String(parsed.execution_tier || '').toUpperCase() === 'TIER_A_LOCKSCREEN_SAFE'
    ? 'TIER_A_LOCKSCREEN_SAFE'
    : 'TIER_B_REQUIRES_UNLOCK';
  return {
    execution_tier: tier,
    target_app: parsed.target_app ? String(parsed.target_app) : null,
    spoken_ack: sanitizeForSpeech(parsed.spoken_ack, voicePersona),
    spoken_result: sanitizeForSpeech(parsed.spoken_result, voicePersona),
  };
}

export async function planIntentAndTier(payload, opts = {}) {
  const voicePersona = String(payload.voice_persona || 'warm_friend');
  const lines = [
    `GOAL: ${payload.goal}`,
    buildPersonaDirective(payload),
  ];
  if (Array.isArray(payload.library_hints) && payload.library_hints.length > 0) {
    lines.push(`LIBRARY_HINTS: ${JSON.stringify(payload.library_hints.slice(0, 6))}`);
  }
  if (payload.deviceContext) {
    lines.push(`DEVICE_CONTEXT: ${JSON.stringify(payload.deviceContext)}`);
  }
  const parser = (text, label) => extractPlanJson(text, label, voicePersona);
  return runResilientInference(
    { ...payload, step: 1, maxSteps: payload.maxSteps || 15, requiresPlanning: false },
    PLAN_SYSTEM_PROMPT,
    lines.join('\n'),
    null,
    false,
    parser,
    'plan',
    opts,
  );
}

async function runResilientInference(
  payload,
  systemPrompt,
  prompt,
  screenshot,
  needsMultimodal,
  parser,
  resultFieldName,
  {
    env = process.env,
    fetchImpl = fetch,
    healthRegistry = defaultHealthRegistry,
    sleepImpl = sleep,
    logger = (entry) => console.log(JSON.stringify(entry)),
    nowFn = () => Date.now(),
  } = {},
) {
  const startedAtMs = nowFn();
  const configs = getProviderConfigs(env);
  const orderedIds = buildOrderedProviderIds(
    configs,
    needsMultimodal,
    healthRegistry,
    startedAtMs,
    payload.preferred_provider,
  );
  if (orderedIds.length === 0) {
    return {
      ok: false,
      statusCode: 503,
      error: 'No AI providers are currently configured or available.',
      attempts: [],
    };
  }

  const attempts = [];
  const failureSummaries = [];

  for (let i = 0; i < orderedIds.length; i++) {
    const id = orderedIds[i];
    const cfg = configs[id];
    const maxTokens = computeTaskMaxTokens(payload, cfg.maxTokensCap, env);
    const maxRetriesForProvider = orderedIds.length - i === 1 ? 1 : 0;

    for (let attempt = 0; attempt <= maxRetriesForProvider; attempt++) {
      const elapsedMs = nowFn() - startedAtMs;
      const remainingMs = TOTAL_REQUEST_BUDGET_MS - elapsedMs;
      if (remainingMs < 1500) {
        failureSummaries.push(`${cfg.label}: skipped due to request time budget`);
        break;
      }

      const callTimeoutMs = Math.min(cfg.timeoutMs, remainingMs);
      const callStartMs = nowFn();

      try {
        let result;
        if (id === 'gemini') {
          result = await invokeGemini(cfg, systemPrompt, prompt, screenshot, maxTokens, callTimeoutMs, fetchImpl, parser);
        } else if (id === 'groq') {
          const isGptOss = cfg.model.toLowerCase().includes('gpt-oss');
          const groqMaxTokens = isGptOss ? Math.max(maxTokens, 900) : maxTokens;
          const groqExtraBody = isGptOss ? { reasoning_effort: 'low' } : {};
          result = await invokeOpenAiCompatible(
            cfg,
            'https://api.groq.com/openai/v1/chat/completions',
            systemPrompt,
            prompt,
            null,
            groqMaxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
            {},
            groqExtraBody,
          );
        } else if (id === 'nvidia') {
          const isReasoningModel = cfg.model.toLowerCase().includes('nemotron-3.5-lightning') ||
            cfg.model.toLowerCase().includes('nemotron-3-nano') ||
            cfg.model.toLowerCase().includes('nemotron-3-ultra');
          const nvidiaExtraBody = isReasoningModel
            ? { chat_template_kwargs: { enable_thinking: false } }
            : {};
          result = await invokeOpenAiCompatible(
            cfg,
            'https://integrate.api.nvidia.com/v1/chat/completions',
            systemPrompt,
            prompt,
            null,
            maxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
            {},
            nvidiaExtraBody,
          );
        } else if (id === 'openrouter') {
          result = await invokeOpenAiCompatible(
            cfg,
            'https://openrouter.ai/api/v1/chat/completions',
            systemPrompt,
            prompt,
            screenshot,
            maxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
            { 'X-Title': 'Mimore Android OS Agent' },
          );
        }

        const latencyMs = nowFn() - callStartMs;
        healthRegistry.recordSuccess(id, latencyMs);

        attempts.push({
          provider: id,
          model: cfg.model,
          attempt,
          ok: true,
          latencyMs,
          maxTokens,
          tokenUsage: result.tokenUsage,
        });

        logger({
          event: 'mimore_provider_success',
          step: payload.step,
          provider: id,
          model: cfg.model,
          latencyMs,
          maxTokens,
          tokenUsage: result.tokenUsage,
          fallbackUsed: i > 0,
        });

        const baseBody = {
          providerUsed: result.providerUsed,
          escalatedToVision: result.escalatedToVision,
          failoverReason: failureSummaries.length > 0 ? failureSummaries.join(' -> ') : null,
          telemetry: {
            latencyMs,
            maxTokens,
            tokenUsage: result.tokenUsage,
            attempts,
          },
        };
        if (resultFieldName === 'plan') {
          Object.assign(baseBody, result.parsed);
        } else {
          baseBody[resultFieldName] = result.parsed;
          if (typeof result.parsed?.spoken_ack === 'string') {
            baseBody.spoken_ack = result.parsed.spoken_ack;
          }
          if (typeof result.parsed?.spoken_result === 'string') {
            baseBody.spoken_result = result.parsed.spoken_result;
          }
        }

        return {
          ok: true,
          statusCode: 200,
          body: baseBody,
        };
      } catch (rawErr) {
        const latencyMs = nowFn() - callStartMs;
        const isAbort = rawErr?.name === 'TimeoutError' || rawErr?.name === 'AbortError';
        const err = rawErr?.status
          ? rawErr
          : createProviderError(
              isAbort ? 408 : 502,
              true,
              false,
              isAbort ? `${cfg.label} timed out after ${callTimeoutMs}ms` : `${cfg.label}: ${rawErr?.message || rawErr}`,
            );

        attempts.push({
          provider: id,
          model: cfg.model,
          attempt,
          ok: false,
          status: err.status,
          permanent: err.permanent,
          latencyMs,
          error: err.message,
        });

        logger({
          event: 'mimore_provider_error',
          step: payload.step,
          provider: id,
          model: cfg.model,
          attempt,
          status: err.status,
          permanent: err.permanent,
          latencyMs,
          error: err.message,
        });

        // Permanent errors (402, 401/403) & slow 408 timeouts -> never retry blindly inside tight budget.
        if (err.permanent || !err.retryable || err.status === 408 || attempt >= maxRetriesForProvider) {
          healthRegistry.recordFailure(id, err, nowFn());
          failureSummaries.push(err.message);
          break;
        }

        const backoffMs = computeJitteredBackoffMs(attempt);
        logger({
          event: 'mimore_provider_retry_backoff',
          step: payload.step,
          provider: id,
          backoffMs,
          nextAttempt: attempt + 1,
        });
        await sleepImpl(backoffMs);
      }
    }
  }

  return {
    ok: false,
    statusCode: 503,
    error: `All backend providers failed: ${failureSummaries.join(' | ')}`,
    attempts,
  };
}
