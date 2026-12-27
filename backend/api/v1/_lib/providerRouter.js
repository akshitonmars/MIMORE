/**
 * Resilient multi-provider AI orchestration for Mimore backend.
 * Manages per-provider timeouts, task-scoped max_tokens, exponential backoff
 * with jitter, permanent vs. retryable error classification, and circuit-breaker
 * health states without exposing any credentials.
 */

import {
  CORE_AGENT_SYSTEM_PROMPT,
  MODULAR_PLAN_SYSTEM_PROMPT,
  buildModularPlanUserPrompt,
  buildModularStepUserPrompt,
} from './intelligencePromptBuilder.js';

const DEFAULT_TIMEOUTS_MS = {
  self_hosted_gui: 4000,
  groq: 3500,
  groq_120b: 3500,
  gemini_vision: 7500,
  gemini: 3500,
  qwen_vl: 4000,
  cloudflare: 4000,
  openrouter: 4000,
  nvidia: 3500,
};

const PER_PROVIDER_DEFAULT_CAPS = {
  self_hosted_gui: 320,
  groq: 320,
  groq_120b: 320,
  gemini_vision: 320,
  gemini: 320,
  qwen_vl: 320,
  cloudflare: 320,
  openrouter: 320,
  nvidia: 320,
};

// Overall budgets: XML_ONLY = 3.5s/provider & 12s total; SOM_VISION = 4s/provider & 16s total
// (comfortably inside Android OkHttp's shared 30s readTimeout / 35s callTimeout).
const TOTAL_REQUEST_BUDGET_MS = 12000;
const VISION_REQUEST_BUDGET_MS = 16000;
const TRANSIENT_MODEL_COOLDOWN_MS = 45 * 1000;
const GROQ_RATE_LIMIT_COOLDOWN_MS = 60 * 1000;
const OPENROUTER_INFLIGHT_COOLDOWN_MS = 20 * 1000;
const noThinkingModels = new Set();
const PERMANENT_BILLING_COOLDOWN_MS = 30 * 60 * 1000;
const PERMANENT_AUTH_COOLDOWN_MS = 30 * 60 * 1000;
const RATE_LIMIT_BASE_COOLDOWN_MS = 45 * 1000;
const TRANSIENT_BASE_COOLDOWN_MS = 45 * 1000;
const MAX_COOLDOWN_MS = 30 * 60 * 1000;

export const SYSTEM_PROMPT = CORE_AGENT_SYSTEM_PROMPT;

function parseIntEnv(env, key, fallback, min = 1, max = 120000) {
  const raw = Number(env[key]);
  if (!Number.isFinite(raw) || raw <= 0) return fallback;
  return Math.max(min, Math.min(max, Math.floor(raw)));
}

export function parseCloudflareCredentials(env = process.env) {
  const rawSecret = String(
    env.CLOUDFLARE_API_TOKEN ||
      env.CLOUDFLARE_API_KEY ||
      env.CLOUDFLARE_AI_API_KEY ||
      env.CLOUDFLARE_WORKERS_AI_API_KEY ||
      '',
  ).trim();
  let apiKey = rawSecret;
  let accountId = String(env.CLOUDFLARE_ACCOUNT_ID || env.CF_ACCOUNT_ID || '').trim();
  const compositeMatch = rawSecret.match(/^([a-f0-9]{32})[:/](.+)$/i);
  if (!accountId && compositeMatch) {
    accountId = compositeMatch[1];
    apiKey = compositeMatch[2].trim();
  }
  const endpointRaw = String(env.CLOUDFLARE_AI_ENDPOINT || env.CLOUDFLARE_AI_BASE_URL || '').trim();
  let endpointUrl = '';
  if (endpointRaw) {
    const trimmedUrl = endpointRaw.replace(/\/+$/, '');
    endpointUrl = trimmedUrl.endsWith('/chat/completions')
      ? trimmedUrl
      : `${trimmedUrl}/chat/completions`;
  }
  return { apiKey, accountId, endpointUrl };
}

export function getProviderConfigs(env = process.env) {
  const cfCreds = parseCloudflareCredentials(env);
  const cfModel = String(env.CLOUDFLARE_AI_MODEL || '@cf/meta/llama-4-scout-17b-16e-instruct').trim();
  const cfSupportsVision = !cfModel.toLowerCase().includes('llama-3.3') && !cfModel.toLowerCase().includes('deepseek');
  const selfHostedUrl = String(env.SELF_HOSTED_GUI_URL || '').trim().replace(/\/+$/, '');
  const selfHostedKey = String(env.SELF_HOSTED_GUI_KEY || '').trim();
  const openRouterKey = String(env.OPENROUTER_API_KEY || '').trim();
  const nvidiaKey = String(env.NVIDIA_NIM_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  const qwenVlModel = String(env.QWEN_VL_MODEL || 'qwen/qwen3-vl-8b-instruct').trim();
  const qwenVlKey = openRouterKey || nvidiaKey;
  const qwenVlBaseUrl = openRouterKey
    ? 'https://openrouter.ai/api/v1/chat/completions'
    : 'https://integrate.api.nvidia.com/v1/chat/completions';

  return {
    self_hosted_gui: {
      id: 'self_hosted_gui',
      label: 'Self-Hosted GUI',
      apiKey: selfHostedUrl ? (selfHostedKey || 'no-auth') : '',
      endpointUrl: selfHostedUrl
        ? (selfHostedUrl.endsWith('/chat/completions') ? selfHostedUrl : `${selfHostedUrl}/v1/chat/completions`)
        : '',
      model: String(env.SELF_HOSTED_GUI_MODEL || 'MAI-UI-8B').trim(),
      timeoutMs: parseIntEnv(env, 'SELF_HOSTED_GUI_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.self_hosted_gui, 1500, 20000),
      maxTokensCap: parseIntEnv(env, 'SELF_HOSTED_GUI_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.self_hosted_gui, 128, 2048),
      supportsVision: true,
    },
    gemini_vision: {
      id: 'gemini_vision',
      label: 'Gemini Vision',
      apiKey: geminiKey,
      model: String(env.GEMINI_VISION_MODEL || 'gemini-3.8-flash').trim(),
      timeoutMs: parseIntEnv(env, 'GEMINI_VISION_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.gemini_vision, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'GEMINI_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.gemini_vision, 128, 4096),
      supportsVision: true,
    },
    gemini: {
      id: 'gemini',
      label: 'Gemini',
      apiKey: geminiKey,
      model: String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim(),
      timeoutMs: parseIntEnv(env, 'GEMINI_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.gemini, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'GEMINI_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.gemini, 128, 4096),
      supportsVision: true,
    },
    qwen_vl: {
      id: 'qwen_vl',
      label: 'Qwen3-VL',
      apiKey: qwenVlKey,
      endpointUrl: qwenVlBaseUrl,
      model: qwenVlModel,
      timeoutMs: parseIntEnv(env, 'QWEN_VL_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.qwen_vl, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'QWEN_VL_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.qwen_vl, 128, 4096),
      supportsVision: true,
    },
    groq: {
      id: 'groq',
      label: 'Groq',
      apiKey: groqKey,
      model: String(env.GROQ_MODEL || 'openai/gpt-oss-20b').trim(),
      timeoutMs: parseIntEnv(env, 'GROQ_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.groq, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'GROQ_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.groq, 128, 4096),
      supportsVision: false,
    },
    groq_120b: {
      id: 'groq_120b',
      label: 'Groq 120B',
      apiKey: groqKey,
      model: String(env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-120b').trim(),
      timeoutMs: parseIntEnv(env, 'GROQ_FALLBACK_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.groq_120b, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'GROQ_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.groq_120b, 128, 4096),
      supportsVision: false,
    },
    cloudflare: {
      id: 'cloudflare',
      label: 'Cloudflare',
      apiKey: cfCreds.apiKey,
      accountId: cfCreds.accountId,
      endpointUrl: cfCreds.endpointUrl,
      model: cfModel,
      timeoutMs: parseIntEnv(env, 'CLOUDFLARE_AI_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.cloudflare, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'CLOUDFLARE_AI_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.cloudflare, 128, 4096),
      supportsVision: cfSupportsVision,
    },
    nvidia: {
      id: 'nvidia',
      label: 'NVIDIA NIM',
      apiKey: nvidiaKey,
      model: String(env.NVIDIA_NIM_MODEL || 'nvidia/nemotron-3.5-lightning-30b-a3b').trim(),
      timeoutMs: parseIntEnv(env, 'NVIDIA_NIM_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.nvidia, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'NVIDIA_NIM_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.nvidia, 128, 4096),
      supportsVision: false,
    },
    openrouter: {
      id: 'openrouter',
      label: 'OpenRouter',
      apiKey: openRouterKey,
      model: String(env.OPENROUTER_MODEL || 'google/gemini-3.8-flash').trim(),
      timeoutMs: parseIntEnv(env, 'OPENROUTER_TIMEOUT_MS', DEFAULT_TIMEOUTS_MS.openrouter, 2000, 25000),
      maxTokensCap: parseIntEnv(env, 'OPENROUTER_MAX_TOKENS', PER_PROVIDER_DEFAULT_CAPS.openrouter, 128, 4096),
      supportsVision: true,
    },
  };
}

/**
 * Optional OmniParser v2 adapter (YOLOv9-E icon_detect + Florence-2 icon_caption).
 * Strictly zero-latency no-op when OMNIPARSER_URL is unset.
 */
export async function mergeOmniParserDetections(
  prunedScreenText,
  screenshotBase64,
  { env = process.env, fetchImpl = fetch, clickableCount = 0, isLoopRecovery = false } = {},
) {
  const parserUrl = String(env.OMNIPARSER_URL || '').trim().replace(/\/+$/, '');
  if (!parserUrl || !screenshotBase64) return prunedScreenText;
  // Only invoke OmniParser v2 when XML clickable coverage is low or recovering from a loop.
  if (clickableCount >= 6 && !isLoopRecovery) return prunedScreenText;
  const apiKey = String(env.OMNIPARSER_API_KEY || '').trim();
  const headers = { 'Content-Type': 'application/json' };
  if (apiKey) headers.Authorization = `Bearer ${apiKey}`;

  try {
    const resp = await fetchImpl(`${parserUrl}/parse`, {
      method: 'POST',
      headers,
      signal: AbortSignal.timeout(2000),
      body: JSON.stringify({ image_base64: screenshotBase64 }),
    });
    if (!resp.ok) return prunedScreenText;
    const data = await resp.json();
    const icons = Array.isArray(data?.elements) ? data.elements : [];
    if (icons.length === 0) return prunedScreenText;

    const xmlBoxes = extractNormalizedXmlBoxes(prunedScreenText);
    const merged = [];
    for (const el of icons) {
      if (merged.length >= 15) break;
      const bbox = normalizeOmniBox(el.bbox);
      if (!bbox) continue;
      // Skip icons that already overlap an existing XML node (IoU >= 0.4).
      if (xmlBoxes.some((xb) => computeBoxIoU(bbox, xb) >= 0.4)) continue;
      const label = String(el.caption || el.content || 'icon').trim().slice(0, 40);
      const cx = Math.round(((bbox[0] + bbox[2]) / 2) * 1000);
      const cy = Math.round(((bbox[1] + bbox[3]) / 2) * 1000);
      merged.push(`[CV_ICON] "${label}" (x=${cx},y=${cy})`);
    }
    if (merged.length === 0) return prunedScreenText;
    return `${prunedScreenText}\nOMNIPARSER_ICONS:\n${merged.join('\n')}`;
  } catch (err) {
    console.warn(JSON.stringify({ event: 'omniparser_fallback', reason: err?.name === 'TimeoutError' ? 'timeout_2000ms' : 'error' }));
    return prunedScreenText;
  }
}

function extractNormalizedXmlBoxes(prunedScreenText) {
  const text = String(prunedScreenText || '');
  const sizeMatch = /SCREEN_SIZE=(\d+)x(\d+)/.exec(text);
  const screenW = sizeMatch ? Math.max(1, Number(sizeMatch[1])) : 1080;
  const screenH = sizeMatch ? Math.max(1, Number(sizeMatch[2])) : 2400;
  const boxes = [];
  const boxRegex = /\[(\d+),(\d+),(\d+),(\d+)\]/g;
  let m;
  while ((m = boxRegex.exec(text)) !== null) {
    const l = Number(m[1]) / screenW;
    const t = Number(m[2]) / screenH;
    const r = Number(m[3]) / screenW;
    const b = Number(m[4]) / screenH;
    if (r > l && b > t) boxes.push([l, t, r, b]);
  }
  return boxes;
}

function normalizeOmniBox(bbox) {
  if (!Array.isArray(bbox) || bbox.length !== 4) return null;
  const nums = bbox.map(Number);
  if (nums.some((n) => !Number.isFinite(n))) return null;
  const [x1, y1, x2, y2] = nums.some((n) => n > 1.01) ? nums.map((n) => n / 1000) : nums;
  if (x2 <= x1 || y2 <= y1) return null;
  return [x1, y1, x2, y2];
}

function computeBoxIoU(a, b) {
  const interW = Math.max(0, Math.min(a[2], b[2]) - Math.max(a[0], b[0]));
  const interH = Math.max(0, Math.min(a[3], b[3]) - Math.max(a[1], b[1]));
  const inter = interW * interH;
  if (inter <= 0) return 0;
  const areaA = Math.max(0, a[2] - a[0]) * Math.max(0, a[3] - a[1]);
  const areaB = Math.max(0, b[2] - b[0]) * Math.max(0, b[3] - b[1]);
  const union = areaA + areaB - inter;
  return union > 0 ? inter / union : 0;
}

/**
 * Non-blocking warm-up ping fired during /v1/agent/plan when SELF_HOSTED_GUI_URL is set.
 */
export function warmSelfHostedGuiEndpoint({ env = process.env, fetchImpl = fetch } = {}) {
  const baseUrl = String(env.SELF_HOSTED_GUI_URL || '').trim().replace(/\/+$/, '');
  if (!baseUrl) return Promise.resolve(false);
  const key = String(env.SELF_HOSTED_GUI_KEY || '').trim();
  const headers = key ? { Authorization: `Bearer ${key}` } : {};
  const healthUrl = baseUrl.endsWith('/chat/completions')
    ? baseUrl.replace(/\/v1\/chat\/completions$/, '/health')
    : `${baseUrl}/health`;
  return fetchImpl(healthUrl, {
    method: 'GET',
    headers,
    signal: AbortSignal.timeout(1500),
  })
    .then((r) => Boolean(r?.ok))
    .catch(() => false);
}

export function computeTaskMaxTokens(payload, providerCap, env = process.env) {
  // Hard-cap at 320 tokens across both XML_ONLY and SOM_VISION calls to preserve latency
  // and Groq's 8,000 TPM budget (env override still supported when explicitly set).
  const baseLimit = parseIntEnv(env, 'MAX_TOKENS_STEP', 320, 128, 1280);
  return Math.min(baseLimit, providerCap);
}

export function sanitizeForSpeech(text, voicePersona = 'warm_friend') {
  if (voicePersona === 'quiet_mode') return '';
  let cleaned = String(text || '')
    .replace(/https?:\/\/\S+/gi, '')
    .replace(/[*_`~#>\[\]]+/g, ' ')
    .replace(/₹\s*(\d+(?:,\d+)*(?:\.\d+)?)/g, '$1 rupees')
    .replace(/\bRs\.?\s*(\d+(?:,\d+)*(?:\.\d+)?)/gi, '$1 rupees')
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
  return buildModularStepUserPrompt(payload, buildPersonaDirective(payload));
}

export function extractDecisionJson(rawText, providerName, voicePersona = 'warm_friend') {
  const trimmed = String(rawText || '')
    .trim()
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();

  const parsed = parseFirstJsonObject(trimmed);
  if (!parsed) {
    throw createProviderError(502, true, false, `${providerName}: No valid JSON object in response`);
  }
  if (typeof parsed.action !== 'string') {
    throw createProviderError(502, true, false, `${providerName}: Missing action field`);
  }
  // Normalize new schema actions (tap_node, tap_xy, type_text) & coordinates (x/y 0-1000 or x_pct/y_pct 0-1)
  // back to the canonical Android wire format so existing clients keep working seamlessly.
  const rawAction = String(parsed.action || 'ask_user').trim().toLowerCase();
  const normalizedAction = whenActionNormalized(rawAction);
  const toFiniteNum = (v) => {
    if (typeof v === 'number' && Number.isFinite(v)) return v;
    if (typeof v === 'string' && v.trim() !== '') {
      const cleaned = v.trim().replace(/^#/, '');
      const n = Number(cleaned);
      if (Number.isFinite(n)) return n;
    }
    return null;
  };
  const parsedNodeId = toFiniteNum(parsed.node_id);
  const directXPct = toFiniteNum(parsed.x_pct);
  const directYPct = toFiniteNum(parsed.y_pct);
  const rawX = directXPct ?? toFiniteNum(parsed.x);
  const rawY = directYPct ?? toFiniteNum(parsed.y);
  // Reject explicit out-of-range x_pct / y_pct (e.g. Qwen3-VL returning raw pixel ratios like 2.377)
  // rather than letting Android clamp them to the bottom navigation bar.
  if (normalizedAction === 'tap' && parsedNodeId === null) {
    if (directXPct !== null && (directXPct < 0 || directXPct > 1)) {
      throw createProviderError(502, true, false, `${providerName}: invalid out-of-range x_pct=${directXPct}`);
    }
    if (directYPct !== null && (directYPct < 0 || directYPct > 1)) {
      throw createProviderError(502, true, false, `${providerName}: invalid out-of-range y_pct=${directYPct}`);
    }
  }
  const xPct = rawX === null ? null : (directXPct !== null ? directXPct : (rawX > 1 ? rawX / 1000 : rawX));
  const yPct = rawY === null ? null : (directYPct !== null ? directYPct : (rawY > 1 ? rawY / 1000 : rawY));
  if (normalizedAction === 'tap' && (
    (parsedNodeId === null && (xPct === null || yPct === null)) ||
    (xPct !== null && (xPct < 0 || xPct > 1)) ||
    (yPct !== null && (yPct < 0 || yPct > 1))
  )) {
    throw createProviderError(502, true, false, `${providerName}: tap action missing valid node_id or normalized [0,1] coordinates`);
  }
  const conciseThought = String(parsed.thought || '').trim().split(/\s+/).slice(0, 12).join(' ');

  const resolvedUri = parsed.uri != null && String(parsed.uri).trim() ? String(parsed.uri).trim() : null;
  const resolvedAppName = parsed.app_name ?? parsed.app ?? parsed.target ?? parsed.target_app ?? parsed.package ?? parsed.package_name;
  let resolvedText = parsed.text != null ? String(parsed.text) : null;
  if (normalizedAction === 'deep_link' && (!resolvedText || !resolvedText.trim()) && resolvedUri) {
    resolvedText = resolvedUri;
  }
  if ((normalizedAction === 'open_app' || normalizedAction === 'open_settings') && (!resolvedText || !resolvedText.trim())) {
    if (resolvedAppName != null && String(resolvedAppName).trim()) {
      resolvedText = String(resolvedAppName).trim();
    } else {
      const hintSource = `${parsed.short_label || ''} ${parsed.thought || ''}`;
      const match = /\b(?:open(?:ed)?|launch(?:ed)?|start(?:ed)?|switch(?:ed)? to)\s+([A-Za-z][A-Za-z0-9+._-]{1,24})/i.exec(hintSource);
      if (match && !/^(the|an|a|app|it|this|settings|screen|note|chat|video|search)$/i.test(match[1])) {
        resolvedText = match[1];
      }
    }
  }

  return {
    action: normalizedAction,
    node_id: parsedNodeId !== null ? Math.trunc(parsedNodeId) : null,
    app_name: resolvedAppName != null ? String(resolvedAppName).trim() : null,
    uri: resolvedUri,
    x_pct: xPct,
    y_pct: yPct,
    x: toFiniteNum(parsed.x),
    y: toFiniteNum(parsed.y),
    text: resolvedText,
    submit: Boolean(parsed.submit),
    direction: parsed.direction != null ? String(parsed.direction) : null,
    short_label: deriveShortLabel({ ...parsed, action: normalizedAction, text: resolvedText }),
    thought: conciseThought,
    spoken_ack: sanitizeForSpeech(parsed.spoken_ack, voicePersona),
    spoken_result: sanitizeForSpeech(parsed.spoken_result, voicePersona),
    expected_outcome: typeof parsed.expected_outcome === 'string' ? parsed.expected_outcome.trim() : '',
    summary_cards: Array.isArray(parsed.summary_cards) ? parsed.summary_cards : [],
    captured_items: Array.isArray(parsed.captured_items) ? parsed.captured_items : [],
  };
}

export function parseFirstJsonObject(rawText) {
  const cleaned = String(rawText || '')
    .trim()
    .replace(/^```(?:json)?\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();
  const start = cleaned.indexOf('{');
  if (start < 0) return null;
  let depth = 0;
  let inString = false;
  let escaped = false;
  for (let i = start; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (inString) {
      if (escaped) escaped = false;
      else if (ch === '\\') escaped = true;
      else if (ch === '"') inString = false;
      continue;
    }
    if (ch === '"') inString = true;
    else if (ch === '{') depth++;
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
  return null;
}

function whenActionNormalized(rawAction) {
  switch (rawAction) {
    case 'tap_node':
    case 'tap_xy':
      return 'tap';
    case 'type_text':
      return 'type';
    default:
      return rawAction;
  }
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
    case 'deep_link': return txt ? `Opened link` : 'Opened deep link';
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

  // OpenRouter "in-flight" / "in_flight_budget" HTTP 402 is transient concurrency contention,
  // NOT permanent credit exhaustion — use a short 20s cooldown instead of a 30m lockout.
  if (status === 402) {
    const lower = snippet.toLowerCase();
    if (lower.includes('in-flight') || lower.includes('in_flight_budget') || lower.includes('in flight')) {
      return createProviderError(402, true, false, `${providerLabel} HTTP 402 transient in-flight budget: ${snippet}`, OPENROUTER_INFLIGHT_COOLDOWN_MS);
    }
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
    this.providerCooldowns = new Map();
  }

  _key(providerId, model = '') {
    return model ? `${providerId}:${model}` : providerId;
  }

  getState(providerId, model = '') {
    const k = this._key(providerId, model);
    if (!this.states.has(k)) {
      this.states.set(k, {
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
    return this.states.get(k);
  }

  isAvailable(providerId, nowMs = Date.now(), model = '') {
    const state = this.getState(providerId, model);
    const key = this._key(providerId, model);
    if ((state.status === 'exhausted' || state.status === 'cooldown') && nowMs < state.cooldownUntilMs) {
      return false;
    }
    if (state.cooldownUntilMs > 0 && nowMs >= state.cooldownUntilMs) {
      // Half-open recovery: allow probing again.
      state.status = 'degraded';
      state.cooldownUntilMs = 0;
      this.providerCooldowns.delete(key);
    }
    return true;
  }

  recordSuccess(providerId, latencyMs, model = '') {
    const keys = model ? [this._key(providerId, model), providerId] : [providerId];
    for (const k of keys) {
      const state = this.getState(k);
      state.status = 'healthy';
      state.consecutiveFailures = 0;
      state.cooldownUntilMs = 0;
      state.lastErrorCode = null;
      state.lastErrorMessage = null;
      state.lastLatencyMs = latencyMs;
      state.successCount += 1;
      this.providerCooldowns.delete(k);
    }
  }

  recordFailure(providerId, err, nowMs = Date.now(), { isVisionCall = false, model = '' } = {}) {
    const isGroq = providerId === 'groq' || providerId === 'groq_120b';
    const msgLower = String(err.message || '').toLowerCase();
    const isTransient402 = err.status === 402 && !err.permanent && (
      msgLower.includes('in-flight') || msgLower.includes('in_flight_budget') || msgLower.includes('in flight')
    );
    const cooldownMs = isTransient402
      ? OPENROUTER_INFLIGHT_COOLDOWN_MS
      : err.status === 402
        ? PERMANENT_BILLING_COOLDOWN_MS
        : (err.status === 401 || err.status === 403 || err.permanent)
          ? PERMANENT_AUTH_COOLDOWN_MS
          : (err.status === 429 && isGroq)
            ? Math.max(err.retryAfterMs || 0, GROQ_RATE_LIMIT_COOLDOWN_MS)
            : Math.max(err.retryAfterMs || 0, TRANSIENT_MODEL_COOLDOWN_MS);
    const nextStatus = (!isTransient402 && (err.status === 402 || err.status === 401 || err.status === 403 || err.permanent))
      ? 'exhausted'
      : 'cooldown';

    const keys = model ? [this._key(providerId, model), providerId] : [providerId];
    for (const k of keys) {
      const state = this.getState(k);
      state.consecutiveFailures += 1;
      state.failureCount += 1;
      state.lastErrorCode = err.status || 500;
      state.lastErrorMessage = err.message || 'Unknown error';
      state.status = nextStatus;
      state.cooldownUntilMs = nowMs + cooldownMs;
      this.providerCooldowns.set(k, state.cooldownUntilMs);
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

const cloudflareAccountCache = new Map();

async function resolveCloudflareChatUrl(cfg, timeoutMs, fetchImpl) {
  if (cfg.endpointUrl) {
    return cfg.endpointUrl;
  }
  let accountId = cfg.accountId || cloudflareAccountCache.get(cfg.apiKey) || '';
  if (!accountId) {
    const discoverRes = await fetchImpl('https://api.cloudflare.com/client/v4/accounts?per_page=1', {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${cfg.apiKey}`,
        'Content-Type': 'application/json',
      },
      signal: AbortSignal.timeout(Math.min(timeoutMs, 4000)),
    });
    if (discoverRes.ok) {
      const meta = await discoverRes.json();
      const firstId = meta?.result?.[0]?.id;
      if (typeof firstId === 'string' && firstId.trim()) {
        accountId = firstId.trim();
        cloudflareAccountCache.set(cfg.apiKey, accountId);
      }
    }
  }
  if (!accountId) {
    throw createProviderError(
      400,
      false,
      true,
      'Cloudflare Workers AI requires CLOUDFLARE_ACCOUNT_ID alongside your API key/token',
    );
  }
  return `https://api.cloudflare.com/client/v4/accounts/${encodeURIComponent(accountId)}/ai/v1/chat/completions`;
}

function computeJitteredBackoffMs(attemptIndex) {
  const base = 350 * Math.pow(2, attemptIndex);
  const jitter = Math.floor(Math.random() * 250);
  return Math.min(1800, base + jitter);
}

async function sleep(ms) {
  if (ms <= 0) return;
  await new Promise((resolve) => setTimeout(resolve, ms));
}

async function invokeGemini(cfg, systemPrompt, prompt, screenshotBase64, maxTokens, timeoutMs, fetchImpl, parser, thinkingLevel = null) {
  const parts = [{ text: prompt }];
  if (screenshotBase64) {
    parts.push({
      inline_data: { mime_type: 'image/jpeg', data: screenshotBase64 },
    });
  }

  const isGemini3Or4 = /^gemini-[34]/i.test(cfg.model);
  const supportsThinkingConfig = (isGemini3Or4 || /2\.5|flash|pro/i.test(cfg.model)) && !noThinkingModels.has(cfg.model);
  const sendRequest = async (includeThinking) => {
    const generationConfig = {
      temperature: 0.1,
      maxOutputTokens: maxTokens,
      responseMimeType: 'application/json',
    };
    if (includeThinking && supportsThinkingConfig && thinkingLevel !== null) {
      // Never pass thinking_budget / thinkingBudget on Gemini 3+ calls; always use thinkingLevel="LOW".
      generationConfig.thinkingConfig = { thinkingLevel: String(thinkingLevel).toUpperCase() };
    }
    return fetchImpl(
      `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cfg.model)}:generateContent?key=${encodeURIComponent(cfg.apiKey)}`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        signal: AbortSignal.timeout(timeoutMs),
        body: JSON.stringify({
          // Byte-identical static system prompt at the start of every request enables
          // automatic implicit prefix caching across warm calls.
          system_instruction: { parts: [{ text: systemPrompt }] },
          contents: [{ role: 'user', parts }],
          generationConfig,
        }),
      },
    );
  };

  let response = await sendRequest(true);
  if (!response.ok && response.status === 400 && supportsThinkingConfig && thinkingLevel !== null) {
    // Some Gemini models reject thinkingConfig with generic "Request contains an invalid argument."
    // Retry once without thinkingConfig and remember the model in memory.
    await response.text().catch(() => '');
    const retryResp = await sendRequest(false);
    if (retryResp.ok) {
      noThinkingModels.add(cfg.model);
    }
    response = retryResp;
  }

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

function buildOrderedProviderIds(configs, needsMultimodal, healthRegistry, nowMs, preferredProvider = null, isTriage = false, step = 1, perceptionMode = '') {
  // v0.5.0 failover order (gemini-helium removed entirely):
  // - XML_ONLY: Groq (20B) -> Groq (120B) -> Gemini 3.5 Flash-Lite -> NVIDIA NIM -> OpenRouter -> Cloudflare
  // - SOM_VISION: [Self-Hosted GUI (Step 2+)] -> Gemini 3.8 Flash -> Cloudflare Llama 4 Scout -> Qwen3-VL -> OpenRouter (only if healthy)
  let baseOrder;
  if (!needsMultimodal) {
    baseOrder = ['groq', 'groq_120b', 'gemini', 'nvidia', 'openrouter', 'cloudflare'];
  } else {
    const useSelfHosted = Number(step) >= 2 && Boolean(configs.self_hosted_gui?.apiKey);
    baseOrder = useSelfHosted
      ? ['self_hosted_gui', 'gemini_vision', 'cloudflare', 'qwen_vl', 'openrouter', 'groq', 'groq_120b', 'nvidia']
      : ['gemini_vision', 'cloudflare', 'qwen_vl', 'openrouter', 'groq', 'groq_120b', 'nvidia'];
  }

  const configured = baseOrder.filter((id) => Boolean(configs[id]?.apiKey));
  let healthyOrDegraded = configured.filter((id) => healthRegistry.isAvailable(id, nowMs, configs[id]?.model));
  const softCooldown = configured.filter((id) => {
    const st = healthRegistry.getState(id, configs[id]?.model);
    return !healthRegistry.isAvailable(id, nowMs, configs[id]?.model) && st.status === 'cooldown' && id !== 'openrouter';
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
  const screenshot =
    typeof payload.screenshotBase64 === 'string' && payload.screenshotBase64.length > 0
      ? payload.screenshotBase64
      : null;

  const isSomVision = String(payload.perception_mode || '').toUpperCase() === 'SOM_VISION' || Boolean(screenshot);
  const clickableMatches = String(payload.prunedScreenText || '').match(/\[[^\]]*CLICKABLE[^\]]*\]/g);
  const clickableCount = clickableMatches ? clickableMatches.length : 0;
  const enrichedPayload = screenshot && isSomVision && (opts.env || process.env).OMNIPARSER_URL
    ? {
        ...payload,
        prunedScreenText: await mergeOmniParserDetections(payload.prunedScreenText, screenshot, {
          env: opts.env || process.env,
          fetchImpl: opts.fetchImpl || fetch,
          clickableCount,
          isLoopRecovery: Boolean(payload.isLoopRecovery),
        }),
      }
    : payload;
  const prompt = buildUserPrompt(enrichedPayload);

  const rawTaskState = String(payload.task_state || payload.taskState || '');
  // Only route through multimodal/vision order when a screenshot is actually attached.
  // Text-only XML calls (including step 1 / completion check / cart verify) stay on
  // ultra-fast Groq -> Gemini 3.5 Flash-Lite instead of stalling on Cloudflare Llama 4 Scout.
  const needsMultimodal = Boolean(screenshot);

  const voicePersona = String(payload.voice_persona || 'warm_friend');
  const parser = (text, label) => extractDecisionJson(text, label, voicePersona);
  return runResilientInference(enrichedPayload, SYSTEM_PROMPT, prompt, screenshot, needsMultimodal, parser, 'decision', opts);
}

const PLAN_SYSTEM_PROMPT = MODULAR_PLAN_SYSTEM_PROMPT;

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
  const prompt = buildModularPlanUserPrompt(payload, buildPersonaDirective(payload));
  const parser = (text, label) => extractPlanJson(text, label, voicePersona);
  return runResilientInference(
    { ...payload, step: 1, maxSteps: payload.maxSteps || 15, requiresPlanning: false },
    PLAN_SYSTEM_PROMPT,
    prompt,
    null,
    false,
    parser,
    'plan',
    { ...opts, isTriage: true },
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
    isTriage = false,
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
    isTriage,
    payload.step,
    payload.perception_mode,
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
  const exhaustedBillingGroups = new Set();

  const billingGroupFor = (providerId, providerCfg) => {
    if (providerId === 'gemini' || providerId === 'gemini_vision') return 'gemini';
    if (providerId === 'groq' || providerId === 'groq_120b') return 'groq';
    if (providerId === 'qwen_vl') {
      return String(providerCfg?.endpointUrl || '').includes('openrouter.ai') ? 'openrouter' : 'nvidia';
    }
    return providerId;
  };

  for (let i = 0; i < orderedIds.length; i++) {
    const id = orderedIds[i];
    const cfg = configs[id];
    const billingGroup = billingGroupFor(id, cfg);
    if (exhaustedBillingGroups.has(billingGroup)) {
      continue;
    }
    const maxTokens = computeTaskMaxTokens(payload, cfg.maxTokensCap, env);
    const maxRetriesForProvider = orderedIds.length - i === 1 ? 1 : 0;

    for (let attempt = 0; attempt <= maxRetriesForProvider; attempt++) {
      const requestBudgetMs = needsMultimodal ? VISION_REQUEST_BUDGET_MS : TOTAL_REQUEST_BUDGET_MS;
      const elapsedMs = nowFn() - startedAtMs;
      const remainingMs = requestBudgetMs - elapsedMs;
      if (remainingMs < 1500) {
        failureSummaries.push(`${cfg.label}: skipped due to request time budget`);
        break;
      }

      const callTimeoutMs = Math.min(cfg.timeoutMs, remainingMs);
      const callStartMs = nowFn();

      try {
        let result;
        let effectiveMaxTokens = maxTokens;
        if (id === 'gemini' || id === 'gemini_vision') {
          result = await invokeGemini(
            cfg,
            systemPrompt,
            prompt,
            screenshot,
            maxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
            'LOW',
          );
        } else if (id === 'self_hosted_gui') {
          result = await invokeOpenAiCompatible(
            cfg,
            cfg.endpointUrl,
            systemPrompt,
            prompt,
            screenshot,
            maxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
          );
        } else if (id === 'qwen_vl') {
          const headers = cfg.endpointUrl.includes('openrouter.ai') ? { 'X-Title': 'Mimore Android OS Agent' } : {};
          result = await invokeOpenAiCompatible(
            cfg,
            cfg.endpointUrl,
            systemPrompt,
            prompt,
            screenshot,
            maxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
            headers,
          );
        } else if (id === 'groq' || id === 'groq_120b') {
          const isGptOss = cfg.model.toLowerCase().includes('gpt-oss');
          // Reasoning models (openai/gpt-oss-20b / 120b) need 640 output tokens so internal
          // reasoning tokens never starve the JSON response and trigger json_validate_failed.
          effectiveMaxTokens = isGptOss ? 640 : Math.min(maxTokens, 320);
          const groqExtraBody = isGptOss ? { reasoning_effort: 'low' } : {};
          result = await invokeOpenAiCompatible(
            cfg,
            'https://api.groq.com/openai/v1/chat/completions',
            systemPrompt,
            prompt,
            null,
            effectiveMaxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
            {},
            groqExtraBody,
          );
        } else if (id === 'cloudflare') {
          const cfUrl = await resolveCloudflareChatUrl(cfg, callTimeoutMs, fetchImpl);
          result = await invokeOpenAiCompatible(
            cfg,
            cfUrl,
            systemPrompt,
            prompt,
            screenshot,
            maxTokens,
            callTimeoutMs,
            fetchImpl,
            parser,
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
        healthRegistry.recordSuccess(id, latencyMs, cfg.model);

        attempts.push({
          provider: id,
          model: cfg.model,
          attempt,
          ok: true,
          latencyMs,
          maxTokens: effectiveMaxTokens,
          tokenUsage: result.tokenUsage,
        });

        logger({
          event: 'mimore_provider_success',
          step: payload.step,
          provider: id,
          model: cfg.model,
          latencyMs,
          maxTokens: effectiveMaxTokens,
          tokenUsage: result.tokenUsage,
          fallbackUsed: i > 0,
        });

        const baseBody = {
          providerUsed: result.providerUsed,
          escalatedToVision: result.escalatedToVision,
          failoverReason: failureSummaries.length > 0 ? failureSummaries.join(' -> ') : null,
          telemetry: {
            latencyMs,
            maxTokens: effectiveMaxTokens,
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
        // Only cross-skip sibling models on permanent auth/billing errors so backup buckets
        // (groq-20b -> groq-120b) remain active on 429/408/503.
        if (err.permanent || !err.retryable || err.status === 408 || attempt >= maxRetriesForProvider) {
          healthRegistry.recordFailure(id, err, nowFn(), { isVisionCall: Boolean(needsMultimodal), model: cfg.model });
          if (err.permanent) {
            exhaustedBillingGroups.add(billingGroup);
            for (const siblingId of orderedIds) {
              if (siblingId !== id && billingGroupFor(siblingId, configs[siblingId]) === billingGroup) {
                healthRegistry.recordFailure(siblingId, err, nowFn(), { model: configs[siblingId]?.model });
              }
            }
          }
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
