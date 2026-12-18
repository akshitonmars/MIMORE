import { classifyHttpFailure, getProviderConfigs } from './providerRouter.js';

const MODEL_CACHE_TTL_MS = 10 * 60 * 1000;
let cachedGeminiModels = { fetchedAtMs: 0, liveModels: [], ttsModels: [] };

const VOICE_MAP_GEMINI = {
  aria: 'Sulafat',
  calm_female: 'Sulafat',
  rohan: 'Orus',
  warm_male: 'Orus',
  meera: 'Aoede',
  indian_english: 'Aoede',
  kian: 'Puck',
  noor: 'Vindemiatrix',
  sage: 'Kore',
  crisp_neutral: 'Kore',
};

const VOICE_MAP_OPENAI = {
  aria: 'marin',
  calm_female: 'marin',
  rohan: 'cedar',
  warm_male: 'cedar',
  meera: 'coral',
  indian_english: 'coral',
  kian: 'verse',
  noor: 'sage',
  sage: 'alloy',
  crisp_neutral: 'alloy',
};

const VOICE_MAP_SARVAM = {
  aria: 'anushka',
  calm_female: 'anushka',
  rohan: 'abhilash',
  warm_male: 'abhilash',
  meera: 'vidya',
  indian_english: 'anushka',
  kian: 'karun',
  noor: 'manisha',
  sage: 'manisha',
  crisp_neutral: 'manisha',
};

export function resolveGeminiVoiceName(voiceProfile = 'aria') {
  const key = String(voiceProfile || 'aria').trim().toLowerCase();
  return VOICE_MAP_GEMINI[key] || 'Sulafat';
}

export function resolveOpenAiVoiceName(voiceProfile = 'aria') {
  const key = String(voiceProfile || 'aria').trim().toLowerCase();
  return VOICE_MAP_OPENAI[key] || 'marin';
}

export function resolveLanguageCode(voiceProfile = 'aria', languageStyle = 'english') {
  const style = String(languageStyle || 'english').trim().toLowerCase();
  const profile = String(voiceProfile || 'aria').trim().toLowerCase();
  if (style === 'hindi') return 'hi-IN';
  if ((profile === 'crisp_neutral' || profile === 'sage') && style === 'english') return 'en-US';
  return 'en-IN';
}

export function formatTextForNaturalSpeech(rawText) {
  return String(rawText || '')
    .replace(/https?:\/\/\S+/gi, '')
    .replace(/[*_`~#>\[\]]+/g, ' ')
    .replace(/₹\s*(\d+(?:,\d+)*(?:\.\d+)?)/g, '$1 rupees')
    .replace(/\bRs\.?\s*(\d+(?:,\d+)*(?:\.\d+)?)/gi, '$1 rupees')
    .replace(/\s+/g, ' ')
    .trim();
}

export function buildVoiceSystemInstruction({
  voicePersona = 'warm_friend',
  languageStyle = 'english',
  isDeviceLocked = false,
  libraryHints = [],
  conversationHistory = [],
} = {}) {
  const personaGuidance = voicePersona === 'sharp_brief'
    ? 'Be ultra-concise (under 15 words when simple), direct, crisp, zero filler.'
    : voicePersona === 'quiet_mode'
      ? 'Keep spoken replies ultra-short and restrained unless the user asks for details.'
      : 'Speak like a calm, sharp, confident human companion—warm, grounded, conversational pacing with natural pauses and contractions. Never sound like an announcer or robotic text reader.';

  const langGuidance = languageStyle === 'hindi'
    ? 'Speak naturally in conversational Hindi.'
    : languageStyle === 'hinglish'
      ? 'Match the user fluidly across neutral Indian English and natural conversational Hinglish code-switching.'
      : 'Speak in clear, natural, modern, neutral Indian English with authentic phrasing and emphasis. Never stereotype or overuse "Namaste" unless the user greets in Hindi.';

  const lockNote = isDeviceLocked
    ? 'The phone screen is currently locked. For questions, summaries, notifications, or math/facts, answer directly aloud. Only if an app UI needs tapping or opening (e.g. Zomato, Zepto, Gallery, Settings UI), invoke run_phone_task and say briefly that unlocking is needed.'
    : 'The phone is unlocked and ready for direct cross-app actions via run_phone_task.';

  const hintsBlock = Array.isArray(libraryHints) && libraryHints.length > 0
    ? `\nRecent saved Mimore Memory notes:\n${libraryHints.slice(0, 6).map((h) => `- ${h.title}: ${h.content}`).join('\n')}`
    : '';

  const historyBlock = Array.isArray(conversationHistory) && conversationHistory.length > 0
    ? `\nPrior conversation context:\n${conversationHistory.slice(-6).map((t) => `${String(t.role || 'user').toUpperCase()}: ${String(t.text || '').trim()}`).join('\n')}`
    : '';

  return [
    'You are Mimore, a world-class native Android voice assistant.',
    personaGuidance,
    langGuidance,
    'Pronounce Indian names, places, rupee prices, times, and tech terms naturally. Never read markdown syntax, URLs, bullet symbols, or emojis.',
    'Do not use repetitive AI openers like "Sure, I would be happy to help", "Of course!", or "Here is what I found". Jump straight into the natural response.',
    'Remember prior turns in this conversation so follow-ups work seamlessly without repeating context.',
    'When the user asks you to open an app, tap or search inside an app, find a PDF, change phone settings, or message someone on the phone, immediately invoke run_phone_task with a clear one-sentence goal and give a brief natural acknowledgment.',
    lockNote,
    hintsBlock,
    historyBlock,
  ].filter(Boolean).join('\n');
}

function normalizeDetectedLanguage(rawLang, text, hint) {
  const l = String(rawLang || '').trim().toLowerCase();
  const hasDevanagari = /[\u0900-\u097F]/.test(text || '');
  const hinglishCue = /\b(karo|karna|bhejo|batao|dikhao|kya|hai|mein|ko|se|aur|yaar|bhai|nahi|haan)\b/i.test(text || '');
  if (hint === 'hinglish' || hinglishCue || (hasDevanagari && /[a-zA-Z]{2,}/.test(text || ''))) {
    return 'hinglish';
  }
  if (l.startsWith('hi') || l === 'hindi' || hasDevanagari) return 'hi';
  return 'en';
}

async function transcribeWithGroq({ audioBuffer, filename, mimeType, languageHint, env, fetchImpl }) {
  const apiKey = String(env.GROQ_API_KEY || '').trim();
  if (!apiKey) {
    throw { status: 401, retryable: true, message: 'Groq API key not configured' };
  }

  const model = String(env.GROQ_WHISPER_MODEL || 'whisper-large-v3-turbo').trim();
  const timeoutMs = Number(env.GROQ_STT_TIMEOUT_MS) || 7000;

  const form = new FormData();
  form.append('file', new Blob([audioBuffer], { type: mimeType }), filename || 'command.wav');
  form.append('model', model);
  form.append('response_format', 'verbose_json');
  form.append('temperature', '0');

  if (languageHint === 'en') {
    form.append('language', 'en');
  } else if (languageHint === 'hi') {
    form.append('language', 'hi');
  } else {
    form.append(
      'prompt',
      'Mimore Android voice assistant commands in English, Hindi, or Hinglish. App names: Zomato, Zepto, Swiggy, WhatsApp, Gallery.',
    );
  }

  const response = await fetchImpl('https://api.groq.com/openai/v1/audio/transcriptions', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${apiKey}`,
    },
    signal: AbortSignal.timeout(timeoutMs),
    body: form,
  });

  if (!response.ok) {
    const errText = await response.text();
    throw classifyHttpFailure('Groq Whisper', response.status, errText, response.headers?.get?.('retry-after'));
  }

  const data = await response.json();
  const text = String(data?.text || '').trim();
  return {
    text,
    detected_language: normalizeDetectedLanguage(data?.language, text, languageHint),
    provider: 'groq',
  };
}

async function transcribeWithGemini({ audioBuffer, mimeType, languageHint, env, fetchImpl }) {
  const configs = getProviderConfigs(env);
  const cfg = configs.gemini;
  if (!cfg.apiKey) {
    throw { status: 401, retryable: false, message: 'Gemini API key not configured' };
  }

  const safeMime = ['audio/wav', 'audio/x-wav', 'audio/mp4', 'audio/m4a', 'audio/mpeg', 'audio/ogg'].includes(mimeType)
    ? (mimeType === 'audio/x-wav' ? 'audio/wav' : mimeType === 'audio/m4a' ? 'audio/mp4' : mimeType)
    : 'audio/wav';

  const response = await fetchImpl(
    `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cfg.model)}:generateContent?key=${encodeURIComponent(cfg.apiKey)}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      signal: AbortSignal.timeout(cfg.timeoutMs),
      body: JSON.stringify({
        contents: [
          {
            role: 'user',
            parts: [
              {
                text: `Transcribe this spoken command verbatim (language hint: ${languageHint || 'auto'}). Output ONLY JSON: {"text":"...","detected_language":"en|hi|hinglish"}`,
              },
              {
                inline_data: {
                  mime_type: safeMime,
                  data: audioBuffer.toString('base64'),
                },
              },
            ],
          },
        ],
        generationConfig: {
          temperature: 0.0,
          maxOutputTokens: 256,
          responseMimeType: 'application/json',
        },
      }),
    },
  );

  if (!response.ok) {
    const errText = await response.text();
    throw classifyHttpFailure('Gemini STT', response.status, errText, response.headers?.get?.('retry-after'));
  }

  const data = await response.json();
  const rawText = data?.candidates?.[0]?.content?.parts?.find((p) => p?.text)?.text || '{}';
  const cleaned = rawText.trim().replace(/^```json\s*/i, '').replace(/\s*```$/i, '');
  const parsed = JSON.parse(cleaned);
  const text = String(parsed?.text || '').trim();
  return {
    text,
    detected_language: normalizeDetectedLanguage(parsed?.detected_language, text, languageHint),
    provider: 'gemini',
  };
}

export async function transcribeVoiceAudio(
  { audioBuffer, filename = 'command.wav', mimeType = 'audio/wav', languageHint = 'auto' },
  { env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {},
) {
  const startedAt = nowFn();
  const failures = [];

  try {
    const groqRes = await transcribeWithGroq({ audioBuffer, filename, mimeType, languageHint, env, fetchImpl });
    return {
      ok: true,
      statusCode: 200,
      body: {
        ...groqRes,
        latency_ms: nowFn() - startedAt,
      },
    };
  } catch (err) {
    failures.push(err?.message || String(err));
  }

  try {
    const gemRes = await transcribeWithGemini({ audioBuffer, mimeType, languageHint, env, fetchImpl });
    return {
      ok: true,
      statusCode: 200,
      body: {
        ...gemRes,
        latency_ms: nowFn() - startedAt,
        failover_reason: failures.join(' -> '),
      },
    };
  } catch (err) {
    failures.push(err?.message || String(err));
  }

  return {
    ok: false,
    statusCode: 503,
    error: `All STT providers failed: ${failures.join(' | ')}`,
  };
}

function defaultGeminiLiveModels(env = process.env) {
  return [
    String(env.GEMINI_LIVE_MODEL || '').trim(),
    'models/gemini-4-live',
    'models/gemini-3.1-flash-live-preview',
    'models/gemini-2.5-flash-native-audio-latest',
    'models/gemini-2.5-flash-native-audio-preview-12-2025',
  ].filter(Boolean);
}

function defaultGeminiTtsModels(env = process.env) {
  return [
    String(env.GEMINI_TTS_MODEL || '').trim(),
    'models/gemini-3.8-flash-tts',
    'models/gemini-3.8-flash-lite-tts',
    'models/gemini-2.5-flash-preview-tts',
    'models/gemini-2.5-pro-preview-tts',
  ].filter(Boolean);
}

export async function discoverGeminiVoiceModels({ env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {}) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey) return { liveModels: [], ttsModels: [] };

  const now = nowFn();
  if (cachedGeminiModels.fetchedAtMs > 0 && now - cachedGeminiModels.fetchedAtMs < MODEL_CACHE_TTL_MS && env === process.env) {
    return cachedGeminiModels;
  }

  const fallbackLive = defaultGeminiLiveModels(env);
  const fallbackTts = defaultGeminiTtsModels(env);

  try {
    const res = await fetchImpl(`https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key=${encodeURIComponent(apiKey)}`, {
      method: 'GET',
      signal: AbortSignal.timeout(4500),
    });
    if (!res.ok) {
      return { liveModels: fallbackLive, ttsModels: fallbackTts };
    }
    const data = await res.json();
    const models = Array.isArray(data?.models) ? data.models : [];

    const scoreLive = (n) => {
      if (/transcribe/i.test(n)) return -10;
      let s = 0;
      if (n.includes('gemini-4-live')) s += 12;
      if (n.includes('3.8-live')) s += 10;
      if (n.includes('3.1-flash-live')) s += 8;
      if (n.includes('native-audio-latest')) s += 6;
      if (n.includes('native-audio')) s += 3;
      if (n.includes('live')) s += 2;
      return s;
    };

    const bidi = models
      .filter((m) => Array.isArray(m.supportedGenerationMethods) && m.supportedGenerationMethods.includes('bidiGenerateContent'))
      .map((m) => m.name)
      .filter((n) => !/transcribe/i.test(n))
      .sort((a, b) => scoreLive(b) - scoreLive(a));

    const scoreTts = (n) => {
      let s = 0;
      if (n.includes('3.8-flash-tts')) s += 12;
      if (n.includes('3.8-flash-lite-tts')) s += 9;
      if (n.includes('2.5-flash-preview-tts')) s += 6;
      if (n.includes('2.5-pro-preview-tts')) s += 4;
      if (n.includes('flash') && !n.includes('lite')) s += 2;
      return s;
    };

    const tts = models
      .filter((m) => Array.isArray(m.supportedGenerationMethods) && m.supportedGenerationMethods.includes('generateContent') && /tts/i.test(m.name))
      .map((m) => m.name)
      .sort((a, b) => scoreTts(b) - scoreTts(a));

    const discovered = {
      fetchedAtMs: now,
      liveModels: Array.from(new Set([...(env.GEMINI_LIVE_MODEL ? [env.GEMINI_LIVE_MODEL] : []), ...bidi, ...fallbackLive])),
      ttsModels: Array.from(new Set([...(env.GEMINI_TTS_MODEL ? [env.GEMINI_TTS_MODEL] : []), ...tts, ...fallbackTts])),
    };
    if (env === process.env) {
      cachedGeminiModels = discovered;
    }
    return discovered;
  } catch {
    return { liveModels: fallbackLive, ttsModels: fallbackTts };
  }
}

function buildMimoreLiveTools() {
  return [
    {
      functionDeclarations: [
        {
          name: 'run_phone_task',
          description: 'Execute a real action on the Android phone (open apps, search prices/items, send messages, change settings, find local files). Call this whenever device UI control or local action is needed.',
          parameters: {
            type: 'OBJECT',
            properties: {
              goal: { type: 'STRING', description: 'Clear user goal to perform on the phone' },
            },
            required: ['goal'],
          },
        },
        {
          name: 'stop_current_task',
          description: 'Immediately stop any currently running background Mimore automation task.',
          parameters: { type: 'OBJECT', properties: {} },
        },
      ],
    },
  ];
}

export async function createGeminiLiveSession(
  {
    voiceProfile = 'calm_female',
    voicePersona = 'warm_friend',
    languageStyle = 'english',
    isDeviceLocked = false,
    libraryHints = [],
    conversationHistory = [],
  } = {},
  { env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {},
) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, statusCode: 501, error: 'GEMINI_API_KEY is not configured for Live Voice.' };
  }

  const fastCandidates = defaultGeminiLiveModels(env);
  const liveModels = (env === process.env && cachedGeminiModels.fetchedAtMs > 0 && cachedGeminiModels.liveModels.length > 0)
    ? Array.from(new Set([...cachedGeminiModels.liveModels, ...fastCandidates]))
    : (env === process.env ? fastCandidates : (await discoverGeminiVoiceModels({ env, fetchImpl, nowFn })).liveModels);
  const targetModel = liveModels[0] || 'models/gemini-4-live';
  const voiceName = resolveGeminiVoiceName(voiceProfile);
  const languageCode = resolveLanguageCode(voiceProfile, languageStyle);
  const now = nowFn();
  const expireTime = new Date(now + 20 * 60 * 1000).toISOString();
  const newSessionExpireTime = new Date(now + 2 * 60 * 1000).toISOString();

  const systemInstructionText = buildVoiceSystemInstruction({
    voicePersona,
    languageStyle,
    isDeviceLocked,
    libraryHints,
    conversationHistory,
  });

  const liveTools = buildMimoreLiveTools();
  const thinkingConfig = targetModel.includes('2.5')
    ? { thinkingBudget: 0 }
    : { thinkingLevel: 'minimal' };

  const tryCreateToken = async (mode) => {
    const payload = {
      uses: 1,
      expireTime,
      newSessionExpireTime,
    };
    if (mode === 'full') {
      payload.bidiGenerateContentSetup = {
        model: targetModel,
        generationConfig: {
          responseModalities: ['AUDIO'],
          speechConfig: {
            voiceConfig: { prebuiltVoiceConfig: { voiceName } },
            languageCode,
          },
          thinkingConfig,
        },
        realtimeInputConfig: {
          automaticActivityDetection: {
            disabled: false,
            startOfSpeechSensitivity: 'START_SENSITIVITY_HIGH',
            endOfSpeechSensitivity: 'END_SENSITIVITY_HIGH',
            prefixPaddingMs: 120,
            silenceDurationMs: 480,
          },
          activityHandling: 'START_OF_ACTIVITY_INTERRUPTS',
        },
        sessionResumption: {},
        contextWindowCompression: { slidingWindow: {} },
        systemInstruction: { parts: [{ text: systemInstructionText }] },
        tools: liveTools,
        inputAudioTranscription: {},
        outputAudioTranscription: {},
      };
    } else if (mode === 'compat') {
      payload.bidiGenerateContentSetup = {
        model: targetModel,
        generationConfig: {
          responseModalities: ['AUDIO'],
          speechConfig: {
            voiceConfig: { prebuiltVoiceConfig: { voiceName } },
          },
          ...(targetModel.includes('2.5') ? { thinkingConfig: { thinkingBudget: 0 } } : {}),
        },
        sessionResumption: {},
        contextWindowCompression: { slidingWindow: {} },
        systemInstruction: { parts: [{ text: systemInstructionText }] },
        tools: liveTools,
        inputAudioTranscription: {},
        outputAudioTranscription: {},
      };
    } else if (mode === 'basic') {
      payload.bidiGenerateContentSetup = {
        model: targetModel,
        generationConfig: {
          responseModalities: ['AUDIO'],
          speechConfig: {
            voiceConfig: { prebuiltVoiceConfig: { voiceName } },
          },
        },
      };
    }
    return fetchImpl(`https://generativelanguage.googleapis.com/v1alpha/auth_tokens?key=${encodeURIComponent(apiKey)}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      signal: AbortSignal.timeout(7000),
      body: JSON.stringify(payload),
    });
  };

  const modes = ['full', 'compat', 'basic', 'unconstrained'];
  let res = null;
  let usedConstraintLevel = 'full';
  for (const mode of modes) {
    usedConstraintLevel = mode;
    res = await tryCreateToken(mode);
    if (res.ok || res.status !== 400) break;
  }

  if (!res.ok) {
    const errText = await res.text();
    return {
      ok: false,
      statusCode: res.status === 401 || res.status === 403 ? 502 : res.status,
      error: `Gemini ephemeral token error (${res.status}): ${errText.slice(0, 220)}`,
    };
  }

  const tokenData = await res.json();
  const tokenName = String(tokenData?.name || '').trim();
  if (!tokenName) {
    return { ok: false, statusCode: 502, error: 'Gemini auth_tokens returned empty token name.' };
  }

  const wsPath = usedConstraintLevel === 'unconstrained'
    ? 'BidiGenerateContent'
    : 'BidiGenerateContentConstrained';
  const wsEndpoint = `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.${wsPath}?access_token=${encodeURIComponent(tokenName)}`;

  return {
    ok: true,
    statusCode: 200,
    body: {
      provider: 'gemini_live',
      model: targetModel,
      alternate_models: liveModels.slice(0, 4),
      voice_name: voiceName,
      language_code: languageCode,
      websocket_url: wsEndpoint,
      ephemeral_token: tokenName,
      constrained: usedConstraintLevel !== 'unconstrained',
      constraint_level: usedConstraintLevel,
      expires_at: expireTime,
      sample_rate_in: 16000,
      sample_rate_out: 24000,
      tools: liveTools,
      system_instruction: systemInstructionText,
    },
  };
}

export async function createOpenAiRealtimeSession(
  {
    voiceProfile = 'calm_female',
    voicePersona = 'warm_friend',
    languageStyle = 'english',
    isDeviceLocked = false,
    libraryHints = [],
    conversationHistory = [],
  } = {},
  { env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {},
) {
  const apiKey = String(env.OPENAI_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, statusCode: 501, error: 'OPENAI_API_KEY is not configured for OpenAI Realtime.' };
  }

  const model = String(env.OPENAI_REALTIME_MODEL || 'gpt-realtime-2.1').trim();
  const voiceName = resolveOpenAiVoiceName(voiceProfile);
  const systemInstructionText = buildVoiceSystemInstruction({
    voicePersona,
    languageStyle,
    isDeviceLocked,
    libraryHints,
    conversationHistory,
  });

  const openAiTools = [
    {
      type: 'function',
      name: 'run_phone_task',
      description: 'Execute a real action on the Android phone (open apps, search prices/items, send messages, change settings, find local files).',
      parameters: {
        type: 'object',
        properties: {
          goal: { type: 'string', description: 'Clear user goal to perform on the phone' },
        },
        required: ['goal'],
      },
    },
    {
      type: 'function',
      name: 'stop_current_task',
      description: 'Immediately stop any currently running background Mimore automation task.',
      parameters: { type: 'object', properties: {} },
    },
  ];

  const res = await fetchImpl('https://api.openai.com/v1/realtime/client_secrets', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${apiKey}`,
    },
    signal: AbortSignal.timeout(7000),
    body: JSON.stringify({
      session: {
        type: 'realtime',
        model,
        instructions: systemInstructionText,
        audio: {
          input: {
            format: { type: 'audio/pcm', rate: 24000 },
            turn_detection: {
              type: 'semantic_vad',
              eagerness: 'medium',
              create_response: true,
              interrupt_response: true,
            },
          },
          output: {
            format: { type: 'audio/pcm', rate: 24000 },
            voice: voiceName,
          },
        },
        tools: openAiTools,
      },
    }),
  });

  if (!res.ok) {
    const errText = await res.text();
    return {
      ok: false,
      statusCode: res.status === 401 || res.status === 403 ? 502 : res.status,
      error: `OpenAI Realtime client_secrets error (${res.status}): ${errText.slice(0, 220)}`,
    };
  }

  const data = await res.json();
  const value = String(data?.value || '').trim();
  if (!value) {
    return { ok: false, statusCode: 502, error: 'OpenAI client_secrets returned empty token value.' };
  }

  const expiresAtIso = data?.expires_at
    ? new Date(Number(data.expires_at) * 1000).toISOString()
    : new Date(nowFn() + 10 * 60 * 1000).toISOString();

  return {
    ok: true,
    statusCode: 200,
    body: {
      provider: 'openai_realtime',
      model,
      alternate_models: ['gpt-realtime-2.1', 'gpt-realtime-2.1-mini'],
      voice_name: voiceName,
      language_code: resolveLanguageCode(voiceProfile, languageStyle),
      websocket_url: `wss://api.openai.com/v1/realtime?model=${encodeURIComponent(model)}`,
      ephemeral_token: value,
      constrained: true,
      constraint_level: 'session',
      expires_at: expiresAtIso,
      sample_rate_in: 24000,
      sample_rate_out: 24000,
      tools: buildMimoreLiveTools(),
      system_instruction: systemInstructionText,
    },
  };
}

export async function createLiveVoiceSession(
  params = {},
  { env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {},
) {
  const requested = String(params.voiceProvider || env.VOICE_LIVE_PROVIDER || 'auto').trim().toLowerCase();
  const order = requested === 'openai_realtime'
    ? ['openai_realtime', 'gemini_live']
    : ['gemini_live', 'openai_realtime'];

  let lastError = null;
  for (const id of order) {
    if (id === 'gemini_live' && String(env.GEMINI_API_KEY || '').trim()) {
      const res = await createGeminiLiveSession(params, { env, fetchImpl, nowFn });
      if (res.ok) return res;
      lastError = res;
    }
    if (id === 'openai_realtime' && String(env.OPENAI_API_KEY || '').trim()) {
      const res = await createOpenAiRealtimeSession(params, { env, fetchImpl, nowFn });
      if (res.ok) return res;
      lastError = res;
    }
  }

  return lastError || {
    ok: false,
    statusCode: 501,
    error: 'No Live Voice provider key is configured on the server.',
  };
}

function wrapPcm16AsWav(pcmBuf, sampleRate = 24000) {
  const header = Buffer.alloc(44);
  header.write('RIFF', 0, 'ascii');
  header.writeUInt32LE(36 + pcmBuf.length, 4);
  header.write('WAVE', 8, 'ascii');
  header.write('fmt ', 12, 'ascii');
  header.writeUInt32LE(16, 16);
  header.writeUInt16LE(1, 20);
  header.writeUInt16LE(1, 22);
  header.writeUInt32LE(sampleRate, 24);
  header.writeUInt32LE(sampleRate * 2, 28);
  header.writeUInt16LE(2, 32);
  header.writeUInt16LE(16, 34);
  header.write('data', 36, 'ascii');
  header.writeUInt32LE(pcmBuf.length, 40);
  return Buffer.concat([header, pcmBuf]);
}

function buildGeminiTtsContent({ cleanText, voicePersona, languageStyle, includeMetadata = true }) {
  const langLabel = languageStyle === 'hindi'
    ? 'natural conversational Hindi'
    : languageStyle === 'hinglish'
      ? 'natural Indian English and conversational Hinglish'
      : 'warm, clear, neutral Indian English';
  const styleLabel = voicePersona === 'sharp_brief'
    ? 'crisp, direct, confident, conversational'
    : 'calm, warm, confident human companion, natural conversational pacing and emphasis';

  const part = { text: cleanText };
  if (includeMetadata) {
    part.speech_metadata = {
      speaker: 'Mimore',
      style: `${styleLabel} in ${langLabel}`,
    };
  }
  return [{ role: 'user', parts: [part] }];
}

async function getFastGeminiTtsCandidates({ env, fetchImpl }) {
  const defaults = defaultGeminiTtsModels(env);
  if (cachedGeminiModels.fetchedAtMs > 0 && cachedGeminiModels.ttsModels.length > 0 && env === process.env) {
    return Array.from(new Set([...cachedGeminiModels.ttsModels, ...defaults]));
  }
  return defaults;
}

async function synthesizeWithGeminiTts({ cleanText, voiceProfile, voicePersona, languageStyle, env, fetchImpl }) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey) return null;

  const voiceName = resolveGeminiVoiceName(voiceProfile);
  let candidates = await getFastGeminiTtsCandidates({ env, fetchImpl });

  const attemptModels = async (modelList) => {
    for (const modelPath of modelList.slice(0, 3)) {
      const cleanModel = modelPath.replace(/^models\//, '');
      const useMetadata = cleanModel.includes('3.8') || cleanModel.includes('4');
      let res = await fetchImpl(
        `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:generateContent?key=${encodeURIComponent(apiKey)}`,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: AbortSignal.timeout(12000),
          body: JSON.stringify({
            contents: buildGeminiTtsContent({ cleanText, voicePersona, languageStyle, includeMetadata: useMetadata }),
            generationConfig: {
              responseModalities: ['AUDIO'],
              speechConfig: {
                voiceConfig: {
                  prebuiltVoiceConfig: { voiceName },
                },
              },
            },
          }),
        },
      );
      if (!res.ok && res.status === 400 && useMetadata) {
        res = await fetchImpl(
          `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:generateContent?key=${encodeURIComponent(apiKey)}`,
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            signal: AbortSignal.timeout(12000),
            body: JSON.stringify({
              contents: buildGeminiTtsContent({ cleanText, voicePersona, languageStyle, includeMetadata: false }),
              generationConfig: {
                responseModalities: ['AUDIO'],
                speechConfig: {
                  voiceConfig: {
                    prebuiltVoiceConfig: { voiceName },
                  },
                },
              },
            }),
          },
        );
      }
      if (!res.ok) continue;
      const data = await res.json();
      const parts = data?.candidates?.[0]?.content?.parts || [];
      const pcmChunks = [];
      let sampleRate = 24000;
      for (const part of parts) {
        const inline = part?.inlineData || part?.inline_data;
        if (inline?.data) {
          const mime = String(inline.mimeType || inline.mime_type || '');
          const rateMatch = mime.match(/rate=(\d+)/i);
          if (rateMatch) sampleRate = Number(rateMatch[1]) || 24000;
          pcmChunks.push(Buffer.from(inline.data, 'base64'));
        }
      }
      if (pcmChunks.length > 0) {
        const rawPcm = Buffer.concat(pcmChunks);
        return {
          ok: true,
          statusCode: 200,
          provider: `gemini_tts (${cleanModel}:${voiceName})`,
          contentType: 'audio/wav',
          audioBuffer: wrapPcm16AsWav(rawPcm, sampleRate),
        };
      }
    }
    return null;
  };

  const direct = await attemptModels(candidates);
  if (direct) return direct;

  const discovered = await discoverGeminiVoiceModels({ env, fetchImpl });
  if (discovered.ttsModels.length > 0) {
    return attemptModels(discovered.ttsModels);
  }
  return null;
}

function normalizeProviderAlias(rawProvider) {
  const p = String(rawProvider || 'auto').trim().toLowerCase();
  if (p === 'gemini' || p === 'gemini_live' || p === 'gemini_tts') return 'gemini';
  if (p === 'openai' || p === 'openai_realtime' || p === 'openai_tts') return 'openai';
  if (p === 'elevenlabs' || p === 'cartesia' || p === 'sarvam') return p;
  return 'auto';
}

export async function synthesizeCloudSpeech(
  { text, voiceProfile = 'calm_female', voicePersona = 'warm_friend', speechRate = 1.0, languageStyle = 'english', voiceProvider = 'auto' },
  { env = process.env, fetchImpl = fetch } = {},
) {
  const cleanText = formatTextForNaturalSpeech(text);
  if (!cleanText) {
    return { ok: false, statusCode: 400, error: 'Missing text' };
  }

  const preferred = normalizeProviderAlias(
    voiceProvider && voiceProvider !== 'auto' ? voiceProvider : (env.VOICE_TTS_PROVIDER || 'auto'),
  );
  const elevenKey = String(env.ELEVENLABS_API_KEY || '').trim();
  const cartesiaKey = String(env.CARTESIA_API_KEY || '').trim();
  const openAiKey = String(env.OPENAI_API_KEY || '').trim();
  const sarvamKey = String(env.SARVAM_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();

  const tryProvider = async (id) => {
    if (id === 'elevenlabs' && elevenKey) {
      const isMale = voiceProfile === 'warm_male' || voiceProfile === 'rohan' || voiceProfile === 'kian';
      const voiceId = String(
        isMale
          ? (env.ELEVENLABS_VOICE_MALE || env.ELEVENLABS_VOICE_ID || 'pNInz6obpgDQGcFmaJgB')
          : (env.ELEVENLABS_VOICE_FEMALE || env.ELEVENLABS_VOICE_ID || '21m00Tcm4TlvDq8ikWAM'),
      ).trim();
      const modelId = String(env.ELEVENLABS_TTS_MODEL || 'eleven_v4_turbo').trim();
      const res = await fetchImpl(
        `https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(voiceId)}/stream?optimize_streaming_latency=4&output_format=pcm_24000`,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'xi-api-key': elevenKey },
          signal: AbortSignal.timeout(10000),
          body: JSON.stringify({
            text: cleanText,
            model_id: modelId,
            voice_settings: { stability: 0.48, similarity_boost: 0.78, style: 0.25, speed: Math.max(0.8, Math.min(1.25, Number(speechRate) || 1.0)) },
          }),
        },
      );
      if (res.ok) {
        const pcm = Buffer.from(await res.arrayBuffer());
        return {
          ok: true,
          statusCode: 200,
          provider: `elevenlabs (${modelId})`,
          contentType: 'audio/wav',
          audioBuffer: wrapPcm16AsWav(pcm, 24000),
        };
      }
    }

    if (id === 'cartesia' && cartesiaKey) {
      const voiceId = String(env.CARTESIA_VOICE_ID || 'a0e99841-438c-4a64-b679-ae501e7d6091').trim();
      const modelId = String(env.CARTESIA_MODEL || 'sonic-3.6').trim();
      const res = await fetchImpl('https://api.cartesia.ai/tts/bytes', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-API-Key': cartesiaKey,
          'Cartesia-Version': '2025-04-16',
        },
        signal: AbortSignal.timeout(10000),
        body: JSON.stringify({
          model_id: modelId,
          transcript: cleanText,
          language: languageStyle === 'hindi' ? 'hi' : 'en',
          voice: { mode: 'id', id: voiceId },
          output_format: { container: 'raw', encoding: 'pcm_s16le', sample_rate: 24000 },
        }),
      });
      if (res.ok) {
        const pcm = Buffer.from(await res.arrayBuffer());
        return {
          ok: true,
          statusCode: 200,
          provider: `cartesia (${modelId})`,
          contentType: 'audio/wav',
          audioBuffer: wrapPcm16AsWav(pcm, 24000),
        };
      }
    }

    if (id === 'sarvam' && sarvamKey) {
      const speaker = VOICE_MAP_SARVAM[voiceProfile] || 'anushka';
      const targetLang = languageStyle === 'hindi' ? 'hi-IN' : 'en-IN';
      const res = await fetchImpl('https://api.sarvam.ai/text-to-speech', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'api-subscription-key': sarvamKey,
        },
        signal: AbortSignal.timeout(10000),
        body: JSON.stringify({
          text: cleanText,
          target_language_code: targetLang,
          speaker,
          model: String(env.SARVAM_TTS_MODEL || 'bulbul:v4-flash').trim(),
          speech_sample_rate: 24000,
          output_audio_codec: 'wav',
          pace: Math.max(0.75, Math.min(1.5, Number(speechRate) || 1.0)),
        }),
      });
      if (res.ok) {
        const data = await res.json();
        const b64 = Array.isArray(data?.audios) ? data.audios[0] : null;
        if (b64) {
          return {
            ok: true,
            statusCode: 200,
            provider: `sarvam (${speaker})`,
            contentType: 'audio/wav',
            audioBuffer: Buffer.from(b64, 'base64'),
          };
        }
      }
    }

    if (id === 'openai' && openAiKey) {
      const isMale = voiceProfile.includes('male') || voiceProfile === 'rohan' || voiceProfile === 'kian';
      const voice = isMale ? 'onyx' : resolveOpenAiVoiceName(voiceProfile);
      const res = await fetchImpl('https://api.openai.com/v1/audio/speech', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${openAiKey}` },
        signal: AbortSignal.timeout(10000),
        body: JSON.stringify({
          model: String(env.OPENAI_TTS_MODEL || 'gpt-4o-mini-tts').trim(),
          voice,
          input: cleanText,
          instructions: 'Speak like a calm, confident, warm companion with natural pauses and conversational rhythm.',
          response_format: 'mp3',
          speed: Math.max(0.75, Math.min(1.5, Number(speechRate) || 1.0)),
        }),
      });
      if (res.ok) {
        const buf = Buffer.from(await res.arrayBuffer());
        return {
          ok: true,
          statusCode: 200,
          provider: `openai (${voice})`,
          contentType: 'audio/mpeg',
          audioBuffer: buf,
        };
      }
    }

    if (id === 'gemini' && geminiKey) {
      return synthesizeWithGeminiTts({ cleanText, voiceProfile, voicePersona, languageStyle, env, fetchImpl });
    }
    return null;
  };

  const baseOrder = ['elevenlabs', 'cartesia', 'gemini', 'sarvam', 'openai'];
  const order = preferred !== 'auto'
    ? [preferred, ...baseOrder.filter((v) => v !== preferred)]
    : baseOrder;

  for (const id of order) {
    try {
      const out = await tryProvider(id);
      if (out?.ok) return out;
    } catch {
      // Fall through cleanly to next configured neural TTS provider
    }
  }

  return {
    ok: false,
    statusCode: 501,
    error: 'Cloud TTS not configured on server; falling back to on-device TTS.',
  };
}

async function pumpEvenPcmStream(reader, onPcmChunk) {
  let residual = null;
  let totalBytes = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (value && value.length > 0) {
      let buf = Buffer.from(value);
      if (residual) {
        buf = Buffer.concat([residual, buf]);
        residual = null;
      }
      if (buf.length % 2 === 1) {
        residual = buf.subarray(buf.length - 1);
        buf = buf.subarray(0, buf.length - 1);
      }
      if (buf.length > 0) {
        totalBytes += buf.length;
        onPcmChunk(buf);
      }
    }
  }
  return totalBytes;
}

/**
 * Low-latency progressive PCM streaming (24kHz, 16-bit LE mono) across
 * ElevenLabs, Cartesia Sonic 3.6, Gemini 3.8 Flash TTS SSE, OpenAI PCM, and Sarvam fallback.
 */
export async function synthesizeCloudSpeechStream(
  { text, voiceProfile = 'calm_female', voicePersona = 'warm_friend', speechRate = 1.0, languageStyle = 'english', voiceProvider = 'auto', onPcmChunk, onMeta },
  { env = process.env, fetchImpl = fetch } = {},
) {
  const cleanText = formatTextForNaturalSpeech(text);
  if (!cleanText) {
    return { ok: false, statusCode: 400, error: 'Missing text' };
  }

  const preferred = normalizeProviderAlias(
    voiceProvider && voiceProvider !== 'auto' ? voiceProvider : (env.VOICE_TTS_PROVIDER || 'auto'),
  );
  const elevenKey = String(env.ELEVENLABS_API_KEY || '').trim();
  const cartesiaKey = String(env.CARTESIA_API_KEY || '').trim();
  const openAiKey = String(env.OPENAI_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();

  const baseOrder = ['elevenlabs', 'cartesia', 'gemini', 'openai', 'sarvam'];
  const order = preferred !== 'auto'
    ? [preferred, ...baseOrder.filter((v) => v !== preferred)]
    : baseOrder;

  for (const id of order) {
    try {
      if (id === 'elevenlabs' && elevenKey) {
        const isMale = voiceProfile === 'warm_male' || voiceProfile === 'rohan' || voiceProfile === 'kian';
        const voiceId = String(
          isMale
            ? (env.ELEVENLABS_VOICE_MALE || env.ELEVENLABS_VOICE_ID || 'pNInz6obpgDQGcFmaJgB')
            : (env.ELEVENLABS_VOICE_FEMALE || env.ELEVENLABS_VOICE_ID || '21m00Tcm4TlvDq8ikWAM'),
        ).trim();
        const modelId = String(env.ELEVENLABS_TTS_MODEL || 'eleven_v4_turbo').trim();
        const res = await fetchImpl(
          `https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(voiceId)}/stream?optimize_streaming_latency=4&output_format=pcm_24000`,
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'xi-api-key': elevenKey },
            signal: AbortSignal.timeout(15000),
            body: JSON.stringify({
              text: cleanText,
              model_id: modelId,
              voice_settings: { stability: 0.48, similarity_boost: 0.78, style: 0.25, speed: Math.max(0.8, Math.min(1.25, Number(speechRate) || 1.0)) },
            }),
          },
        );
        if (res.ok && res.body) {
          onMeta?.({ provider: `elevenlabs (${modelId})`, sampleRate: 24000 });
          const bytes = await pumpEvenPcmStream(res.body.getReader(), onPcmChunk);
          if (bytes > 0) return { ok: true, provider: `elevenlabs (${modelId})`, sampleRate: 24000 };
        }
      }

      if (id === 'cartesia' && cartesiaKey) {
        const voiceId = String(env.CARTESIA_VOICE_ID || 'a0e99841-438c-4a64-b679-ae501e7d6091').trim();
        const modelId = String(env.CARTESIA_MODEL || 'sonic-3.6').trim();
        const res = await fetchImpl('https://api.cartesia.ai/tts/bytes', {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-API-Key': cartesiaKey,
            'Cartesia-Version': '2025-04-16',
          },
          signal: AbortSignal.timeout(15000),
          body: JSON.stringify({
            model_id: modelId,
            transcript: cleanText,
            language: languageStyle === 'hindi' ? 'hi' : 'en',
            voice: { mode: 'id', id: voiceId },
            output_format: { container: 'raw', encoding: 'pcm_s16le', sample_rate: 24000 },
          }),
        });
        if (res.ok && res.body) {
          onMeta?.({ provider: `cartesia (${modelId})`, sampleRate: 24000 });
          const bytes = await pumpEvenPcmStream(res.body.getReader(), onPcmChunk);
          if (bytes > 0) return { ok: true, provider: `cartesia (${modelId})`, sampleRate: 24000 };
        }
      }

      if (id === 'openai' && openAiKey) {
        const isMale = voiceProfile.includes('male') || voiceProfile === 'rohan' || voiceProfile === 'kian';
        const voice = isMale ? 'cedar' : resolveOpenAiVoiceName(voiceProfile);
        const res = await fetchImpl('https://api.openai.com/v1/audio/speech', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${openAiKey}` },
          signal: AbortSignal.timeout(15000),
          body: JSON.stringify({
            model: String(env.OPENAI_TTS_MODEL || 'gpt-4o-mini-tts').trim(),
            voice,
            input: cleanText,
            instructions: 'Speak naturally like a calm, confident human friend with realistic intonation and conversational pacing.',
            response_format: 'pcm',
            speed: Math.max(0.75, Math.min(1.5, Number(speechRate) || 1.0)),
          }),
        });
        if (res.ok && res.body) {
          onMeta?.({ provider: `openai (gpt-4o-mini-tts:${voice})`, sampleRate: 24000 });
          const bytes = await pumpEvenPcmStream(res.body.getReader(), onPcmChunk);
          if (bytes > 0) return { ok: true, provider: `openai (gpt-4o-mini-tts:${voice})`, sampleRate: 24000 };
        }
      }

      if (id === 'gemini' && geminiKey) {
        const candidates = await getFastGeminiTtsCandidates({ env, fetchImpl });
        const voiceName = resolveGeminiVoiceName(voiceProfile);

        for (const modelPath of candidates.slice(0, 3)) {
          const cleanModel = modelPath.replace(/^models\//, '');
          const useMetadata = cleanModel.includes('3.8') || cleanModel.includes('4');
          let res = await fetchImpl(
            `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:streamGenerateContent?alt=sse&key=${encodeURIComponent(geminiKey)}`,
            {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              signal: AbortSignal.timeout(18000),
              body: JSON.stringify({
                contents: buildGeminiTtsContent({ cleanText, voicePersona, languageStyle, includeMetadata: useMetadata }),
                generationConfig: {
                  responseModalities: ['AUDIO'],
                  speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName } } },
                },
              }),
            },
          );
          if (!res.ok && res.status === 400 && useMetadata) {
            res = await fetchImpl(
              `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:streamGenerateContent?alt=sse&key=${encodeURIComponent(geminiKey)}`,
              {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                signal: AbortSignal.timeout(18000),
                body: JSON.stringify({
                  contents: buildGeminiTtsContent({ cleanText, voicePersona, languageStyle, includeMetadata: false }),
                  generationConfig: {
                    responseModalities: ['AUDIO'],
                    speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName } } },
                  },
                }),
              },
            );
          }
          if (!res.ok || !res.body) continue;

          let sentMeta = false;
          let streamedBytes = 0;
          let sampleRate = 24000;
          const decoder = new TextDecoder();
          let sseBuf = '';
          const reader = res.body.getReader();

          while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            sseBuf += decoder.decode(value, { stream: true });
            let nlIdx;
            while ((nlIdx = sseBuf.indexOf('\n')) !== -1) {
              const line = sseBuf.slice(0, nlIdx).trim();
              sseBuf = sseBuf.slice(nlIdx + 1);
              if (!line.startsWith('data:')) continue;
              const jsonStr = line.slice(5).trim();
              if (!jsonStr || jsonStr === '[DONE]') continue;
              try {
                const event = JSON.parse(jsonStr);
                const parts = event?.candidates?.[0]?.content?.parts || [];
                for (const part of parts) {
                  const inline = part?.inlineData || part?.inline_data;
                  if (inline?.data) {
                    const mime = String(inline.mimeType || inline.mime_type || '');
                    const rateMatch = mime.match(/rate=(\d+)/i);
                    sampleRate = rateMatch ? Number(rateMatch[1]) || 24000 : sampleRate;
                    if (!sentMeta) {
                      onMeta?.({ provider: `gemini_tts (${cleanModel}:${voiceName})`, sampleRate });
                      sentMeta = true;
                    }
                    const chunkBuf = Buffer.from(inline.data, 'base64');
                    if (chunkBuf.length > 0) {
                      streamedBytes += chunkBuf.length;
                      onPcmChunk(chunkBuf);
                    }
                  }
                }
              } catch {
                // Skip malformed SSE line
              }
            }
          }
          if (streamedBytes > 0) {
            return { ok: true, provider: `gemini_tts (${cleanModel}:${voiceName})`, sampleRate };
          }
        }
      }
    } catch {
      // Fall through cleanly to next configured streaming provider
    }
  }

  const fallback = await synthesizeCloudSpeech(
    { text: cleanText, voiceProfile, voicePersona, speechRate, languageStyle, voiceProvider },
    { env, fetchImpl },
  );
  if (!fallback.ok) return fallback;

  if (fallback.contentType === 'audio/wav' && fallback.audioBuffer.length > 44) {
    onMeta?.({ provider: fallback.provider || 'cloud_tts', sampleRate: 24000 });
    onPcmChunk(fallback.audioBuffer.subarray(44));
    return { ok: true, provider: fallback.provider, sampleRate: 24000 };
  }
  return fallback;
}
