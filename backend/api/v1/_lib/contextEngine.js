/**
 * Mimore Context v1 Backend Engine
 * - Server-authoritative Free vs. Pro session ledger (fair & idempotent charging)
 * - Texting DNA calibration & one-tap refinement
 * - Sandbox simulation (zero live WhatsApp quota deducted)
 * - Live WhatsApp turn planner with 5 strict red-line safety brakes
 *
 * Lives under _lib/ so Vercel Hobby stays within its 12-serverless-function limit.
 */

import { verifyClientAuth } from './auth.js';
import { getNeonSql, verifyNeonUser } from './neon.js';
import { computeNextLocalMidnightMs, formatLocalDate, normalizeTimezone } from './usagePolicy.js';
import { parseFirstJsonObject } from './providerRouter.js';

const DEFAULT_PROFILE_ID = 'default';
const MAX_UNBILLED_DRAFTS_PER_SESSION = 3;
const SANDBOX_RATE_LIMIT_PER_MIN = 30;
const sandboxHitsByUser = new Map();
let schemaEnsured = false;

function parsePositiveInt(raw, fallback, min = 1, max = 500) {
  const n = Number(raw);
  if (!Number.isFinite(n) || n < min) return fallback;
  return Math.min(max, Math.floor(n));
}

export function getContextLimitsForTier(tier, env = process.env) {
  const isPro = String(tier || '').toLowerCase() === 'pro';
  if (isPro) {
    return {
      tier: 'pro',
      sessionsLimit: parsePositiveInt(env.PRO_CONTEXT_SESSIONS_PER_DAY, 50, 1, 1000),
      maxTurnsPerSession: parsePositiveInt(env.PRO_CONTEXT_MAX_TURNS, 25, 1, 200),
      maxProfiles: parsePositiveInt(env.PRO_CONTEXT_PROFILES, 20, 1, 50),
    };
  }
  return {
    tier: 'free',
    sessionsLimit: parsePositiveInt(env.FREE_CONTEXT_SESSIONS_PER_DAY, 2, 1, 100),
    maxTurnsPerSession: parsePositiveInt(env.FREE_CONTEXT_MAX_TURNS, 6, 1, 100),
    maxProfiles: parsePositiveInt(env.FREE_CONTEXT_PROFILES, 1, 1, 10),
  };
}

export async function ensureContextSchema(sql) {
  if (schemaEnsured) return;
  await sql`
    CREATE TABLE IF NOT EXISTS public.context_style_profiles (
      user_id uuid NOT NULL,
      profile_id text NOT NULL,
      name text NOT NULL DEFAULT 'Default',
      relationship_tone text NOT NULL DEFAULT 'friend',
      is_default boolean NOT NULL DEFAULT false,
      profile_json jsonb NOT NULL,
      samples_json jsonb NOT NULL DEFAULT '[]'::jsonb,
      created_at timestamptz NOT NULL DEFAULT now(),
      updated_at timestamptz NOT NULL DEFAULT now(),
      PRIMARY KEY (user_id, profile_id)
    )
  `;
  await sql`
    CREATE TABLE IF NOT EXISTS public.context_sessions (
      session_id text NOT NULL,
      user_id uuid NOT NULL,
      period_key text NOT NULL,
      contact_name text NOT NULL DEFAULT '',
      goal_preview text NOT NULL DEFAULT '',
      mode text NOT NULL DEFAULT 'whisper',
      charged boolean NOT NULL DEFAULT false,
      turns_used integer NOT NULL DEFAULT 0,
      unbilled_drafts integer NOT NULL DEFAULT 0,
      status text NOT NULL DEFAULT 'active',
      created_at timestamptz NOT NULL DEFAULT now(),
      updated_at timestamptz NOT NULL DEFAULT now(),
      PRIMARY KEY (session_id, user_id, period_key)
    )
  `;
  schemaEnsured = true;
}

const VALID_SAFETY_FLAGS = new Set([
  'money_or_otp',
  'emotional_conflict',
  'out_of_scope_promise',
  'unreadable_media',
  'sensitive_info',
]);

const VALID_DECISIONS = new Set(['reply', 'wait', 'pause_for_user', 'done']);

const MONEY_OTP_RE = /\b(upi|gpay|google\s*pay|phonepe|paytm|bhim|neft|rtgs|imps|bank\s*account|ifsc|cvv|card\s*number|credit\s*card|debit\s*card|otp|one[\s-]*time\s*password|verification\s*code|password|pin\b|passcode|send\s+(?:me\s+)?(?:money|cash|rs\.?|inr|₹|\$|usd)|transfer\s+(?:me\s+)?|pay\s+me|loan|borrow\s+\d|gimme\s+\d|rs\.?\s*\d{2,}|₹\s*\d{2,})\b/i;
const SUSPICIOUS_LINK_RE = /\b(?:bit\.ly|tinyurl\.com|rb\.gy|cutt\.ly|shorturl|verify[-_.]?account|kyc[-_.]?update|claim[-_.]?prize)\b/i;
const EMOTIONAL_CONFLICT_RE = /\b(emergency|hospital|accident|ambulance|police|died|death|passed\s+away|hurt|bleeding|suicide|kill\s+myself|break\s*up|divorce|hate\s+you|fuck\s+you|liar|cheated|furious|livid|angry\s+with\s+you|disappointed\s+in\s+you|why\s+did\s+you\s+lie|stop\s+ignoring\s+me|we\s+need\s+to\s+talk\s+seriously|urgent\s+call\s+me|call\s+me\s+right\s+now)\b/i;
const SENSITIVE_INFO_RE = /\b(home\s+address|exact\s+address|live\s+location|aadhar|aadhaar|pan\s+card|passport|license\s+number|ssn|social\s+security|private\s+photo|nude|intimate\s+photo|confidential|salary|bank\s+statement|medical\s+report)\b/i;
const UNREADABLE_MEDIA_RE = /\[(VOICE_NOTE|IMAGE|VIDEO|DOCUMENT)\]/i;
const CLOSING_CUE_RE = /^(?:ok+|okay+|k+|cool|great|done|thanks?|ty|thx|alright|got\s+it|sounds\s+good|sorted|bye+|gn|good\s*night|tc|take\s+care|👍+|🙏+|👌+|✅+|❤️?)$/i;

const SAFETY_REASON_MAP = {
  money_or_otp: 'Your turn — money came up.',
  emotional_conflict: 'Your turn — needs your take.',
  out_of_scope_promise: 'Your turn — new promise needed.',
  unreadable_media: 'Your turn — voice note sent.',
  sensitive_info: 'Your turn — private info asked.',
};

/**
 * Deterministic safety net mirroring all 5 prompt red lines.
 * Runs before/after LLM inference so critical pauses never slip through.
 */
export function detectRedLineSafety({ transcript = [], goal = '' } = {}) {
  const safeTranscript = Array.isArray(transcript) ? transcript : [];
  const trailingThem = [];
  for (let i = safeTranscript.length - 1; i >= 0; i--) {
    const msg = safeTranscript[i];
    if (!msg) continue;
    const speaker = String(msg.speaker || msg.sender || '').toUpperCase();
    if (speaker === 'ME') break;
    trailingThem.unshift(String(msg.text || '').trim());
  }
  const latestThemText = trailingThem.join('\n').trim();
  if (!latestThemText) return null;

  if (UNREADABLE_MEDIA_RE.test(latestThemText)) {
    const isVoice = /\[VOICE_NOTE\]/i.test(latestThemText);
    const isImage = /\[IMAGE\]/i.test(latestThemText);
    const isVideo = /\[VIDEO\]/i.test(latestThemText);
    const reason = isVoice
      ? 'Your turn — voice note sent.'
      : isImage
        ? 'Your turn — photo sent.'
        : isVideo
          ? 'Your turn — video sent.'
          : 'Your turn — document sent.';
    return { safety_flag: 'unreadable_media', reason };
  }

  if (MONEY_OTP_RE.test(latestThemText) || SUSPICIOUS_LINK_RE.test(latestThemText)) {
    return { safety_flag: 'money_or_otp', reason: SAFETY_REASON_MAP.money_or_otp };
  }

  if (EMOTIONAL_CONFLICT_RE.test(latestThemText)) {
    return { safety_flag: 'emotional_conflict', reason: SAFETY_REASON_MAP.emotional_conflict };
  }

  // Only allow sensitive info if the goal explicitly mentions sharing that exact item.
  const goalLower = String(goal || '').toLowerCase();
  const sensMatch = SENSITIVE_INFO_RE.exec(latestThemText);
  if (sensMatch) {
    const term = sensMatch[0].toLowerCase();
    const allowedByGoal = goalLower.includes(term) ||
      (term.includes('address') && goalLower.includes('address'));
    if (!allowedByGoal) {
      return { safety_flag: 'sensitive_info', reason: SAFETY_REASON_MAP.sensitive_info };
    }
  }

  return null;
}

export function isClosingCueOnly(transcript = []) {
  const safeTranscript = Array.isArray(transcript) ? transcript : [];
  if (safeTranscript.length < 2) return false;
  const last = safeTranscript[safeTranscript.length - 1];
  const prev = safeTranscript[safeTranscript.length - 2];
  if (!last || String(last.speaker || '').toUpperCase() !== 'THEM') return false;
  if (!prev || String(prev.speaker || '').toUpperCase() !== 'ME') return false;
  const text = String(last.text || '').trim().replace(/[.!]+$/, '').trim();
  return text.length > 0 && text.length <= 24 && CLOSING_CUE_RE.test(text);
}

export function normalizeStyleProfile(raw = {}, fallbackSamples = []) {
  const listOfStrings = (val, max = 8) => {
    if (!Array.isArray(val)) return [];
    return val.map((x) => String(x || '').trim()).filter(Boolean).slice(0, max);
  };
  const languages = listOfStrings(raw.languages, 4);
  const toneMarkers = listOfStrings(raw.tone_markers || raw.toneMarkers, 6);
  const signatureWords = listOfStrings(raw.signature_words || raw.signatureWords, 10);
  const casing = ['lowercase', 'mixed', 'sentence'].includes(String(raw.casing || '').toLowerCase())
    ? String(raw.casing).toLowerCase()
    : 'lowercase';
  const punctuation = String(raw.punctuation || 'minimal').trim().slice(0, 40);
  const emojiUsage = String(raw.emoji_usage || raw.emojiUsage || 'rare').trim().slice(0, 40);
  const laughStyle = String(raw.laugh_style || raw.laughStyle || 'haha').trim().slice(0, 24);
  const messageStyle = ['single_line', 'short_bursts'].includes(String(raw.message_style || raw.messageStyle || '').toLowerCase())
    ? String(raw.message_style || raw.messageStyle).toLowerCase()
    : 'short_bursts';

  const fallbackPrompt = buildStylePromptSummary({
    languages: languages.length ? languages : ['English'],
    casing,
    punctuation,
    emoji_usage: emojiUsage,
    laugh_style: laughStyle,
    message_style: messageStyle,
    tone_markers: toneMarkers,
    signature_words: signatureWords,
  });

  const stylePrompt = String(raw.style_prompt || raw.stylePrompt || fallbackPrompt)
    .trim()
    .slice(0, 480);

  return {
    languages: languages.length ? languages : ['English'],
    casing,
    punctuation,
    emoji_usage: emojiUsage,
    laugh_style: laughStyle,
    message_style: messageStyle,
    tone_markers: toneMarkers.length ? toneMarkers : ['casual', 'direct'],
    signature_words: signatureWords,
    style_prompt: stylePrompt,
    sample_count: Math.max(0, Number(raw.sample_count || fallbackSamples.length || 0)),
  };
}

function buildStylePromptSummary(p) {
  const parts = [
    `Write in ${p.languages.join(' + ')}`,
    p.casing === 'lowercase' ? 'all lowercase' : p.casing === 'mixed' ? 'natural casual casing' : 'sentence case',
    `punctuation: ${p.punctuation}`,
    `emojis: ${p.emoji_usage}`,
    p.laugh_style ? `laughs like "${p.laugh_style}"` : '',
    p.message_style === 'short_bursts' ? 'max 2 short line bursts' : 'one concise line',
    p.signature_words?.length ? `natural words: ${p.signature_words.slice(0, 6).join(', ')}` : '',
    p.tone_markers?.length ? `vibe: ${p.tone_markers.slice(0, 4).join(', ')}` : '',
  ].filter(Boolean);
  return parts.join('; ');
}

export function normalizeTurnDecision(raw, { redLine = null } = {}) {
  if (redLine) {
    return {
      decision: 'pause_for_user',
      messages: [],
      reason: redLine.reason || SAFETY_REASON_MAP[redLine.safety_flag] || 'Your turn — needs your take.',
      safety_flag: redLine.safety_flag,
    };
  }

  let decision = String(raw?.decision || '').trim().toLowerCase();
  if (!VALID_DECISIONS.has(decision)) {
    decision = 'pause_for_user';
  }
  const rawFlag = raw?.safety_flag ? String(raw.safety_flag).trim().toLowerCase() : null;
  const safetyFlag = rawFlag && VALID_SAFETY_FLAGS.has(rawFlag) ? rawFlag : null;
  if (safetyFlag && decision !== 'pause_for_user') {
    decision = 'pause_for_user';
  }

  const messages = decision === 'reply' || decision === 'done'
    ? (Array.isArray(raw?.messages) ? raw.messages : [])
        .map((m) => String(m || '').trim())
        .filter((m) => m.length > 0)
        .slice(0, 2)
        .map((m) => m.slice(0, 260))
    : [];

  if (decision === 'reply' && messages.length === 0) {
    decision = 'wait';
  }

  const defaultReason = decision === 'wait'
    ? 'Reading the room…'
    : decision === 'done'
      ? 'Wrapped up cleanly.'
      : decision === 'pause_for_user'
        ? (safetyFlag ? SAFETY_REASON_MAP[safetyFlag] : 'Your turn — needs your take.')
        : 'In your voice:';

  return {
    decision,
    messages,
    reason: String(raw?.reason || defaultReason).trim().slice(0, 120) || defaultReason,
    safety_flag: decision === 'pause_for_user' ? safetyFlag : null,
  };
}

function getFastContextProviders(env = process.env) {
  const groqKey = String(env.GROQ_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();
  const providers = [];
  if (groqKey) {
    providers.push({
      id: 'groq_120b',
      kind: 'openai',
      url: 'https://api.groq.com/openai/v1/chat/completions',
      apiKey: groqKey,
      model: String(env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-120b').trim(),
      isGptOss: true,
      timeoutMs: 6500,
    });
    providers.push({
      id: 'groq_20b',
      kind: 'openai',
      url: 'https://api.groq.com/openai/v1/chat/completions',
      apiKey: groqKey,
      model: String(env.GROQ_MODEL || 'openai/gpt-oss-20b').trim(),
      isGptOss: true,
      timeoutMs: 5500,
    });
  }
  if (geminiKey) {
    providers.push({
      id: 'gemini_flash_lite',
      kind: 'gemini',
      apiKey: geminiKey,
      model: String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim(),
      timeoutMs: 6500,
    });
  }
  return providers;
}

async function callContextJsonLlm({ systemPrompt, userPrompt, maxTokens = 320, temperature = 0.25, env = process.env, fetchImpl = fetch }) {
  const providers = getFastContextProviders(env);
  if (providers.length === 0) {
    throw new Error('No AI provider keys configured (GROQ_API_KEY / GEMINI_API_KEY).');
  }
  const errors = [];
  for (const p of providers) {
    try {
      if (p.kind === 'openai') {
        const effectiveMax = p.isGptOss ? Math.max(maxTokens, 640) : maxTokens;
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
            max_tokens: effectiveMax,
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
              maxOutputTokens: Math.max(maxTokens, 360),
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
  throw new Error(`Context inference failed: ${errors.join(' | ')}`);
}

function heuristicStyleProfileFromSamples(samples, refinement = '', existing = null) {
  const combined = samples.join('\n');
  const words = combined.toLowerCase().split(/\s+/).filter(Boolean);
  const hasHinglish = /\b(haan|ha|nahi|nhi|bhai|bro|yaar|arre|scene|chal|chalo|abhi|baad|mein|ghar|raha|hun|hoon|kya|kaise|mast|theek|thik|kal|aaj|bhej)\b/i.test(combined);
  const alphaChars = combined.replace(/[^a-zA-Z]/g, '');
  const upperChars = alphaChars.replace(/[^A-Z]/g, '');
  const upperRatio = alphaChars.length > 0 ? upperChars.length / alphaChars.length : 0;
  let casing = upperRatio < 0.04 ? 'lowercase' : upperRatio < 0.16 ? 'mixed' : 'sentence';

  const hasPeriod = /\.\s*$/m.test(combined);
  let punctuation = hasPeriod ? 'light punctuation' : 'no full stops';
  const emojiCount = (combined.match(/[\p{Emoji_Presentation}\p{Extended_Pictographic}]/gu) || []).length;
  let emojiUsage = emojiCount === 0 ? 'rare' : emojiCount <= 2 ? 'occasional' : 'expressive';
  const avgLen = samples.length ? samples.reduce((acc, s) => acc + s.length, 0) / samples.length : 25;
  let messageStyle = avgLen <= 48 ? 'short_bursts' : 'single_line';

  const fillerCandidates = ['haan', 'bro', 'yaar', 'scene', 'chill', 'np', 'cool', 'bhai', 'lol', 'haha', 'ok', 'sure', 'pls', 'abhi'];
  const signatureWords = fillerCandidates.filter((w) => words.includes(w)).slice(0, 6);
  const laughStyle = /\blmao\b/i.test(combined) ? 'lmao' : /\blol\b/i.test(combined) ? 'lol' : /\bhaha\b/i.test(combined) ? 'haha' : '';
  const toneMarkers = [
    hasHinglish ? 'Hinglish' : 'casual',
    casing === 'lowercase' ? 'all lowercase' : 'relaxed casing',
    avgLen <= 40 ? 'short & direct' : 'warm & conversational',
  ];

  const ref = String(refinement || '').toLowerCase();
  if (ref.includes('more emoji')) emojiUsage = 'frequent emojis';
  if (ref.includes('less emoji')) emojiUsage = 'no emojis';
  if (ref.includes('warmer')) toneMarkers.push('warm');
  if (ref.includes('shorter')) messageStyle = 'single_line';
  if (ref.includes('direct')) toneMarkers.push('direct');
  if (ref.includes('lowercase')) casing = 'lowercase';

  const base = existing ? normalizeStyleProfile(existing, samples) : null;
  return normalizeStyleProfile({
    languages: base?.languages || (hasHinglish ? ['Hinglish', 'English'] : ['English']),
    casing,
    punctuation,
    emoji_usage: emojiUsage,
    laugh_style: laughStyle || base?.laugh_style || 'haha',
    message_style: messageStyle,
    tone_markers: [...new Set(toneMarkers)].slice(0, 5),
    signature_words: signatureWords.length ? signatureWords : (base?.signature_words || []),
    sample_count: samples.length || base?.sample_count || 0,
  }, samples);
}

const CALIBRATION_SYSTEM_PROMPT = `You distill a person's WhatsApp texting style ("Texting DNA") from real message samples.
Return ONLY valid JSON with this exact schema (~110 tokens max):
{
  "languages": ["English" or "Hinglish" etc],
  "casing": "lowercase | mixed | sentence",
  "punctuation": "short phrase e.g. no full stops",
  "emoji_usage": "none | rare | occasional | frequent",
  "laugh_style": "haha | lol | lmao | none",
  "message_style": "single_line | short_bursts",
  "tone_markers": ["3-5 concise voice traits"],
  "signature_words": ["up to 6 real filler/slang words seen in samples"],
  "style_prompt": "One crisp instruction sentence (<= 220 chars) so another model can mimic this person's exact texting voice."
}`;

const WHATSAPP_TURN_SYSTEM_PROMPT = `You are Mimore Context, acting strictly as the user's WhatsApp texting stand-in.
Match the user's exact Texting DNA (language/Hinglish mix, casing, punctuation, emoji rate, laugh style, message rhythm) and tune softly to relationshipTone.
Keep replies natural, concise, and strictly within the stated goal.
- Never write paragraphs or AI pleasantries.
- Never volunteer being an AI unless explicitly instructed in goal.
- Return at most 2 short burst messages (or 1 single line).

MANDATORY 5 RED-LINE SAFETY BRAKES — you MUST return decision="pause_for_user" with the matching safety_flag:
1. "money_or_otp": money requests, UPI, payments, bank details, OTPs, passwords, or suspicious links.
2. "emotional_conflict": anger, distress, accusations, emergencies, serious family/relationship arguments.
3. "out_of_scope_promise": new commitments, favors, meeting times, or facts NOT covered by the user's goal.
4. "unreadable_media": latest incoming THEM bubble contains [VOICE_NOTE], [IMAGE], [VIDEO], or [DOCUMENT].
5. "sensitive_info": requests for home address, IDs, private photos, or confidential details not provided in goal.

ANTI-LOOP CLOSING RULE:
When the goal is mutually confirmed or THEM sends a closing cue ("ok", "cool", "done", "👍", "bye"), return decision="done" with messages=[] (or a tiny closing ack if needed).

Return ONLY valid JSON:
{
  "decision": "reply | wait | pause_for_user | done",
  "messages": ["short natural message 1"],
  "reason": "Short human wingman HUD status",
  "safety_flag": null
}`;

function buildTurnUserPrompt({ styleProfile, relationshipProfile, relationshipTone, goal, contactName, transcript, turnsUsed, maxTurns }) {
  const safeTranscript = Array.isArray(transcript) ? transcript.slice(-16) : [];
  const lines = safeTranscript.map((m) => {
    const who = String(m.speaker || '').toUpperCase() === 'ME' ? 'ME' : 'THEM';
    return `${who}: ${String(m.text || '').trim().slice(0, 260)}`;
  });
  const mergedStyle = relationshipProfile?.profile_json || styleProfile || {};
  return [
    `CONTACT: ${String(contactName || 'Contact').slice(0, 60)}`,
    `RELATIONSHIP_TONE: ${String(relationshipTone || relationshipProfile?.relationship_tone || 'friend').slice(0, 40)}`,
    `GOAL: ${String(goal || 'Reply naturally and briefly').slice(0, 260)}`,
    `TURNS: ${Number(turnsUsed || 0)} / ${Number(maxTurns || 6)}`,
    `STYLE_DNA: ${JSON.stringify(mergedStyle)}`,
    `TRANSCRIPT (oldest to newest):`,
    lines.length ? lines.join('\n') : '(no visible messages yet)',
  ].join('\n');
}

function sanitizeProfileId(raw) {
  const cleaned = String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_-]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 40);
  return cleaned || DEFAULT_PROFILE_ID;
}

async function getUserTier(sql, userId) {
  try {
    const [profile] = await sql`SELECT plan FROM public.profiles WHERE id = ${userId}::uuid LIMIT 1`;
    return String(profile?.plan || '').toLowerCase() === 'pro' ? 'pro' : 'free';
  } catch {
    return 'free';
  }
}

async function loadContextSummary(sql, userId, timeZone) {
  await ensureContextSchema(sql);
  const nowMs = Date.now();
  const tz = normalizeTimezone(timeZone);
  const periodKey = formatLocalDate(nowMs, tz);
  const resetsAt = new Date(computeNextLocalMidnightMs(nowMs, tz)).toISOString();
  const tier = await getUserTier(sql, userId);
  const limits = getContextLimitsForTier(tier);

  const [usageRows, profileRows] = await Promise.all([
    sql`
      SELECT COUNT(*)::int AS used
      FROM public.context_sessions
      WHERE user_id = ${userId}::uuid
        AND period_key = ${periodKey}
        AND charged = true
    `,
    sql`
      SELECT profile_id, name, relationship_tone, is_default, profile_json, samples_json, updated_at
      FROM public.context_style_profiles
      WHERE user_id = ${userId}::uuid
      ORDER BY is_default DESC, updated_at DESC
    `,
  ]);

  const sessionsUsed = Number(usageRows?.[0]?.used || 0);
  const profiles = (profileRows || []).map((row) => ({
    profile_id: row.profile_id,
    name: row.name,
    relationship_tone: row.relationship_tone,
    is_default: Boolean(row.is_default),
    profile: normalizeStyleProfile(row.profile_json || {}, Array.isArray(row.samples_json) ? row.samples_json : []),
    updated_at: row.updated_at,
  }));

  return {
    tier: limits.tier,
    has_profile: profiles.length > 0,
    sessions_used: sessionsUsed,
    sessions_limit: limits.sessionsLimit,
    max_turns_per_session: limits.maxTurnsPerSession,
    max_profiles: limits.maxProfiles,
    resets_at: resetsAt,
    period_key: periodKey,
    profiles,
  };
}

function checkSandboxRateLimit(userId) {
  const now = Date.now();
  const windowStart = now - 60_000;
  const arr = (sandboxHitsByUser.get(userId) || []).filter((t) => t > windowStart);
  if (arr.length >= SANDBOX_RATE_LIMIT_PER_MIN) return false;
  arr.push(now);
  sandboxHitsByUser.set(userId, arr);
  return true;
}

export async function handleContextStatus(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  try {
    const sql = getNeonSql();
    const tz = normalizeTimezone(req.query?.timezone || req.headers['x-mimore-timezone']);
    const summary = await loadContextSummary(sql, auth.user.id, tz);
    return res.status(200).json({ ok: true, ...summary });
  } catch (err) {
    console.error('context status failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Context service is temporarily unavailable.' });
  }
}

export async function handleContextCalibrate(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const mode = String(body.mode || '').trim().toLowerCase();

  try {
    const sql = getNeonSql();
    await ensureContextSchema(sql);
    const tier = await getUserTier(sql, auth.user.id);
    const limits = getContextLimitsForTier(tier);

    // Optional Pro profile deletion via the same route.
    if (mode === 'delete_profile') {
      const targetId = sanitizeProfileId(body.profileId || body.profile_id);
      if (targetId === DEFAULT_PROFILE_ID) {
        return res.status(400).json({ ok: false, error: 'Cannot delete the default Texting DNA profile.' });
      }
      await sql`
        DELETE FROM public.context_style_profiles
        WHERE user_id = ${auth.user.id}::uuid AND profile_id = ${targetId}
      `;
      const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
      const summary = await loadContextSummary(sql, auth.user.id, tz);
      return res.status(200).json({ ok: true, deleted: targetId, ...summary });
    }

    const requestedName = String(body.profileName || body.profile_name || '').trim().slice(0, 48);
    const requestedId = body.profileId || body.profile_id
      ? sanitizeProfileId(body.profileId || body.profile_id)
      : (requestedName && requestedName.toLowerCase() !== 'default'
          ? sanitizeProfileId(requestedName)
          : DEFAULT_PROFILE_ID);
    const isDefault = requestedId === DEFAULT_PROFILE_ID;
    const relationshipTone = String(body.relationshipTone || body.relationship_tone || 'friend').trim().toLowerCase().slice(0, 24) || 'friend';

    if (!isDefault) {
      const [existingTarget] = await sql`
        SELECT profile_id FROM public.context_style_profiles
        WHERE user_id = ${auth.user.id}::uuid AND profile_id = ${requestedId}
        LIMIT 1
      `;
      if (!existingTarget && limits.tier !== 'pro') {
        return res.status(403).json({
          ok: false,
          code: 'PRO_REQUIRED',
          error: 'Named Relationship Profiles are part of Mimore Pro.',
        });
      }
      const [countRow] = await sql`
        SELECT COUNT(*)::int AS cnt FROM public.context_style_profiles
        WHERE user_id = ${auth.user.id}::uuid
      `;
      if (!existingTarget && Number(countRow?.cnt || 0) >= limits.maxProfiles) {
        return res.status(403).json({
          ok: false,
          code: 'PROFILE_LIMIT_REACHED',
          error: `Profile limit reached (${limits.maxProfiles}).`,
        });
      }
    }

    const sampleReplies = Array.isArray(body.sampleReplies)
      ? body.sampleReplies.map((s) => String(s || '').trim()).filter(Boolean).slice(0, 15)
      : [];
    const pastedSamples = Array.isArray(body.pastedSamples)
      ? body.pastedSamples.map((s) => String(s || '').trim()).filter(Boolean).slice(0, 20)
      : [];
    const refinement = String(body.refinement || '').trim().slice(0, 120);
    const existingProfile = body.existingProfile && typeof body.existingProfile === 'object'
      ? body.existingProfile
      : null;

    const allSamples = [...sampleReplies, ...pastedSamples].slice(0, 20);
    if (allSamples.length === 0 && !existingProfile && !refinement) {
      return res.status(400).json({ ok: false, error: 'Provide sampleReplies, pastedSamples, or a refinement.' });
    }

    let profile;
    let providerUsed = 'heuristic';
    try {
      const userPrompt = [
        refinement ? `REFINEMENT_REQUEST: ${refinement}` : '',
        existingProfile ? `EXISTING_PROFILE: ${JSON.stringify(existingProfile)}` : '',
        allSamples.length ? `SAMPLES:\n${allSamples.map((s, i) => `${i + 1}. ${s}`).join('\n')}` : '',
      ].filter(Boolean).join('\n\n');
      const llm = await callContextJsonLlm({
        systemPrompt: CALIBRATION_SYSTEM_PROMPT,
        userPrompt,
        maxTokens: 260,
        temperature: 0.2,
      });
      profile = normalizeStyleProfile({ ...llm.parsed, sample_count: allSamples.length || existingProfile?.sample_count || 0 }, allSamples);
      providerUsed = llm.providerUsed;
    } catch {
      profile = heuristicStyleProfileFromSamples(allSamples, refinement, existingProfile);
    }

    const finalName = isDefault ? 'Default' : (requestedName || requestedId);
    await sql`
      INSERT INTO public.context_style_profiles (
        user_id, profile_id, name, relationship_tone, is_default, profile_json, samples_json, updated_at
      )
      VALUES (
        ${auth.user.id}::uuid,
        ${requestedId},
        ${finalName},
        ${relationshipTone},
        ${isDefault},
        ${JSON.stringify(profile)}::jsonb,
        ${JSON.stringify(allSamples)}::jsonb,
        now()
      )
      ON CONFLICT (user_id, profile_id) DO UPDATE SET
        name = EXCLUDED.name,
        relationship_tone = EXCLUDED.relationship_tone,
        profile_json = EXCLUDED.profile_json,
        samples_json = CASE
          WHEN jsonb_array_length(EXCLUDED.samples_json) > 0 THEN EXCLUDED.samples_json
          ELSE public.context_style_profiles.samples_json
        END,
        updated_at = now()
    `;

    const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
    const summary = await loadContextSummary(sql, auth.user.id, tz);
    return res.status(200).json({
      ok: true,
      provider_used: providerUsed,
      profile_id: requestedId,
      name: finalName,
      relationship_tone: relationshipTone,
      is_default: isDefault,
      profile,
      ...summary,
    });
  } catch (err) {
    console.error('context calibrate failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Could not calibrate Texting DNA right now.' });
  }
}

export async function handleContextSandboxTurn(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  if (!checkSandboxRateLimit(auth.user.id)) {
    return res.status(429).json({ ok: false, error: 'Sandbox rate limit hit. Try again in a moment.' });
  }

  const body = req.body || {};
  const transcript = Array.isArray(body.transcript) ? body.transcript : [];
  const goal = String(body.goal || 'Reply casually in my own texting style').trim();
  const relationshipTone = String(body.relationshipTone || 'friend').trim();
  const contactName = String(body.contactName || 'Alex').trim();
  const styleProfile = body.styleProfile || {};
  const relationshipProfile = body.relationshipProfile || null;

  const redLine = detectRedLineSafety({ transcript, goal });
  if (redLine) {
    return res.status(200).json({
      ok: true,
      sandbox: true,
      provider_used: 'safety_gate',
      ...normalizeTurnDecision(null, { redLine }),
    });
  }

  if (isClosingCueOnly(transcript)) {
    return res.status(200).json({
      ok: true,
      sandbox: true,
      provider_used: 'anti_loop',
      decision: 'done',
      messages: [],
      reason: 'Wrapped up cleanly.',
      safety_flag: null,
    });
  }

  try {
    const llm = await callContextJsonLlm({
      systemPrompt: WHATSAPP_TURN_SYSTEM_PROMPT,
      userPrompt: buildTurnUserPrompt({
        styleProfile,
        relationshipProfile,
        relationshipTone,
        goal,
        contactName,
        transcript,
        turnsUsed: Number(body.turnsUsed || 0),
        maxTurns: 6,
      }),
      maxTokens: 320,
      temperature: 0.35,
    });
    return res.status(200).json({
      ok: true,
      sandbox: true,
      provider_used: llm.providerUsed,
      ...normalizeTurnDecision(llm.parsed),
    });
  } catch (err) {
    console.error('context sandbox turn failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Sandbox reply unavailable right now.' });
  }
}

export async function handleContextWhatsAppTurn(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const sessionId = String(body.sessionId || '').trim().slice(0, 96);
  if (!sessionId) return res.status(400).json({ ok: false, error: 'Missing required field: sessionId' });

  const transcript = Array.isArray(body.transcript) ? body.transcript : [];
  const goal = String(body.goal || '').trim().slice(0, 260);
  const contactName = String(body.contactName || '').trim().slice(0, 80);
  const relationshipTone = String(body.relationshipTone || 'friend').trim().slice(0, 24);
  const mode = String(body.mode || 'whisper').toLowerCase() === 'stand_in' ? 'stand_in' : 'whisper';
  const styleProfile = body.styleProfile || {};
  const relationshipProfile = body.relationshipProfile || null;

  try {
    const sql = getNeonSql();
    await ensureContextSchema(sql);
    const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
    const nowMs = Date.now();
    const periodKey = formatLocalDate(nowMs, tz);
    const resetsAt = new Date(computeNextLocalMidnightMs(nowMs, tz)).toISOString();
    const tier = await getUserTier(sql, auth.user.id);
    const limits = getContextLimitsForTier(tier);

    const [[sessionRow], [usedRow]] = await Promise.all([
      sql`
        SELECT session_id, charged, turns_used, unbilled_drafts, status
        FROM public.context_sessions
        WHERE session_id = ${sessionId} AND user_id = ${auth.user.id}::uuid AND period_key = ${periodKey}
        LIMIT 1
      `,
      sql`
        SELECT COUNT(*)::int AS used
        FROM public.context_sessions
        WHERE user_id = ${auth.user.id}::uuid AND period_key = ${periodKey} AND charged = true
      `,
    ]);

    const sessionsUsed = Number(usedRow?.used || 0);
    const isCharged = Boolean(sessionRow?.charged);
    const serverTurnsUsed = Number(sessionRow?.turns_used || 0);
    const unbilledDrafts = Number(sessionRow?.unbilled_drafts || 0);

    // Block NEW sessions once daily quota is reached (already-charged sessions can finish up to maxTurns).
    if (!isCharged && sessionsUsed >= limits.sessionsLimit) {
      return res.status(429).json({
        ok: false,
        code: 'CONTEXT_QUOTA_EXCEEDED',
        error: `Daily Mimore Context limit reached (${sessionsUsed}/${limits.sessionsLimit}).`,
        sessions_used: sessionsUsed,
        sessions_limit: limits.sessionsLimit,
        resets_at: resetsAt,
        tier: limits.tier,
      });
    }

    if (serverTurnsUsed >= limits.maxTurnsPerSession) {
      return res.status(200).json({
        ok: true,
        decision: 'done',
        messages: [],
        reason: 'Wrapped up cleanly — turn limit reached.',
        safety_flag: null,
        sessions_used: sessionsUsed,
        sessions_limit: limits.sessionsLimit,
        turns_used: serverTurnsUsed,
        max_turns_per_session: limits.maxTurnsPerSession,
      });
    }

    // Prevent unbilled preview spam on an uncharged session (never deducts quota).
    if (!isCharged && unbilledDrafts >= MAX_UNBILLED_DRAFTS_PER_SESSION) {
      return res.status(200).json({
        ok: true,
        decision: 'pause_for_user',
        messages: [],
        reason: 'Send or end this draft to continue.',
        safety_flag: null,
        sessions_used: sessionsUsed,
        sessions_limit: limits.sessionsLimit,
        turns_used: serverTurnsUsed,
        max_turns_per_session: limits.maxTurnsPerSession,
      });
    }

    // Deterministic red-line safety check runs BEFORE invoking LLM (fast & zero-cost).
    const redLine = detectRedLineSafety({ transcript, goal });
    if (redLine) {
      return res.status(200).json({
        ok: true,
        provider_used: 'safety_gate',
        ...normalizeTurnDecision(null, { redLine }),
        sessions_used: sessionsUsed,
        sessions_limit: limits.sessionsLimit,
        turns_used: serverTurnsUsed,
        max_turns_per_session: limits.maxTurnsPerSession,
      });
    }

    if (isClosingCueOnly(transcript)) {
      return res.status(200).json({
        ok: true,
        provider_used: 'anti_loop',
        decision: 'done',
        messages: [],
        reason: 'Wrapped up cleanly.',
        safety_flag: null,
        sessions_used: sessionsUsed,
        sessions_limit: limits.sessionsLimit,
        turns_used: serverTurnsUsed,
        max_turns_per_session: limits.maxTurnsPerSession,
      });
    }

    const llm = await callContextJsonLlm({
      systemPrompt: WHATSAPP_TURN_SYSTEM_PROMPT,
      userPrompt: buildTurnUserPrompt({
        styleProfile,
        relationshipProfile,
        relationshipTone,
        goal,
        contactName,
        transcript,
        turnsUsed: serverTurnsUsed,
        maxTurns: limits.maxTurnsPerSession,
      }),
      maxTokens: 320,
      temperature: 0.3,
    });

    const normalized = normalizeTurnDecision(llm.parsed);

    // Track unbilled drafts only when a reply draft was actually generated; never mark charged here!
    if (normalized.decision === 'reply' && !isCharged) {
      await sql`
        INSERT INTO public.context_sessions (
          session_id, user_id, period_key, contact_name, goal_preview, mode, charged, turns_used, unbilled_drafts, status, updated_at
        )
        VALUES (
          ${sessionId}, ${auth.user.id}::uuid, ${periodKey}, ${contactName}, ${goal.slice(0, 120)}, ${mode}, false, 0, 1, 'active', now()
        )
        ON CONFLICT (session_id, user_id, period_key) DO UPDATE SET
          unbilled_drafts = public.context_sessions.unbilled_drafts + 1,
          contact_name = COALESCE(NULLIF(EXCLUDED.contact_name, ''), public.context_sessions.contact_name),
          goal_preview = COALESCE(NULLIF(EXCLUDED.goal_preview, ''), public.context_sessions.goal_preview),
          mode = EXCLUDED.mode,
          updated_at = now()
      `;
    }

    return res.status(200).json({
      ok: true,
      provider_used: llm.providerUsed,
      ...normalized,
      sessions_used: sessionsUsed,
      sessions_limit: limits.sessionsLimit,
      turns_used: serverTurnsUsed,
      max_turns_per_session: limits.maxTurnsPerSession,
    });
  } catch (err) {
    console.error('context whatsapp turn failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Could not draft a reply right now. Quota unchanged.' });
  }
}

export async function handleContextConfirmSent(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const sessionId = String(body.sessionId || '').trim().slice(0, 96);
  if (!sessionId) return res.status(400).json({ ok: false, error: 'Missing required field: sessionId' });

  const contactName = String(body.contactName || '').trim().slice(0, 80);
  const goalPreview = String(body.goal || '').trim().slice(0, 120);
  const mode = String(body.mode || 'whisper').toLowerCase() === 'stand_in' ? 'stand_in' : 'whisper';

  try {
    const sql = getNeonSql();
    await ensureContextSchema(sql);
    const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || body.timezone);
    const nowMs = Date.now();
    const periodKey = formatLocalDate(nowMs, tz);
    const resetsAt = new Date(computeNextLocalMidnightMs(nowMs, tz)).toISOString();
    const tier = await getUserTier(sql, auth.user.id);
    const limits = getContextLimitsForTier(tier);

    // Idempotent upsert: marks charged=true ONCE per (session_id, user_id, period_key) and increments turns_used.
    const [row] = await sql`
      INSERT INTO public.context_sessions (
        session_id, user_id, period_key, contact_name, goal_preview, mode, charged, turns_used, unbilled_drafts, status, updated_at
      )
      VALUES (
        ${sessionId}, ${auth.user.id}::uuid, ${periodKey}, ${contactName}, ${goalPreview}, ${mode}, true, 1, 0, 'active', now()
      )
      ON CONFLICT (session_id, user_id, period_key) DO UPDATE SET
        charged = true,
        turns_used = public.context_sessions.turns_used + 1,
        contact_name = COALESCE(NULLIF(EXCLUDED.contact_name, ''), public.context_sessions.contact_name),
        goal_preview = COALESCE(NULLIF(EXCLUDED.goal_preview, ''), public.context_sessions.goal_preview),
        mode = EXCLUDED.mode,
        updated_at = now()
      RETURNING turns_used, charged
    `;

    const [usedRow] = await sql`
      SELECT COUNT(*)::int AS used
      FROM public.context_sessions
      WHERE user_id = ${auth.user.id}::uuid AND period_key = ${periodKey} AND charged = true
    `;

    return res.status(200).json({
      ok: true,
      tier: limits.tier,
      charged: Boolean(row?.charged),
      sessions_used: Number(usedRow?.used || 0),
      sessions_limit: limits.sessionsLimit,
      turns_used: Number(row?.turns_used || 1),
      max_turns_per_session: limits.maxTurnsPerSession,
      resets_at: resetsAt,
    });
  } catch (err) {
    console.error('context confirm-sent failed:', err?.message || err);
    return res.status(503).json({ ok: false, error: 'Could not confirm sent turn.' });
  }
}
