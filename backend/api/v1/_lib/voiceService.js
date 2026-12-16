import { classifyHttpFailure, getProviderConfigs } from './providerRouter.js';

const MODEL_CACHE_TTL_MS = 10 * 60 * 1000;
let cachedGeminiModels = { fetchedAtMs: 0, liveModels: [], ttsModels: [] };

const VOICE_MAP_GEMINI = {
  calm_female: 'Aoede',
  warm_male: 'Orus',
  crisp_neutral: 'Kore',
  indian_english: 'Aoede',
};

export function resolveGeminiVoiceName(voiceProfile = 'calm_female') {
  const key = String(voiceProfile || 'calm_female').trim().toLowerCase();
  return VOICE_MAP_GEMINI[key] || 'Aoede';
}

export function buildVoiceSystemInstruction({
  voicePersona = 'warm_friend',
  languageStyle = 'english',
  isDeviceLocked = false,
  libraryHints = [],
} = {}) {
  const personaGuidance = voicePersona === 'sharp_brief'
    ? 'Be ultra-concise (under 15 words when simple), direct, crisp, zero filler.'
    : voicePersona === 'quiet_mode'
      ? 'Keep spoken replies ultra-short and restrained unless the user asks for details.'
      : 'Speak like a calm, sharp, confident human friend—warm, grounded, natural cadence with contractions, zero robotic filler or announcer cheeriness.';

  const langGuidance = languageStyle === 'hindi'
    ? 'Speak naturally in conversational Hindi.'
    : languageStyle === 'hinglish'
      ? 'Match the user smoothly across neutral Indian English and natural conversational Hinglish code-switching.'
      : 'Speak in natural, clear, neutral Indian English.';

  const lockNote = isDeviceLocked
    ? 'The phone screen is currently locked. For questions, summaries, notifications, or math/facts, answer directly aloud. Only if an app UI needs tapping/opening (e.g. Zomato, Zepto, Gallery, Settings UI), call run_phone_task and say briefly that unlocking is needed.'
    : 'The phone is unlocked and ready for direct cross-app actions via run_phone_task.';

  const hintsBlock = Array.isArray(libraryHints) && libraryHints.length > 0
    ? `\nRecent saved Mimore Memory notes:\n${libraryHints.slice(0, 6).map((h) => `- ${h.title}: ${h.content}`).join('\n')}`
    : '';

  return [
    'You are Mimore, a native Android AI voice assistant.',
    personaGuidance,
    langGuidance,
    'Pronounce prices, times, Indian names, and tech terms cleanly. Never read markdown syntax, URLs, bullet symbols, or emojis.',
    'Do not use repetitive AI openers like "Sure, I would be happy to help" or "Here is what I found". Jump straight into the natural answer.',
    'When the user asks you to open an app, tap/search inside an app, find a PDF, change phone settings, or message someone on the phone, immediately invoke the run_phone_task tool with a clear one-sentence goal.',
    lockNote,
    hintsBlock,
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

export async function discoverGeminiVoiceModels({ env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {}) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey) return { liveModels: [], ttsModels: [] };

  const now = nowFn();
  if (cachedGeminiModels.fetchedAtMs > 0 && now - cachedGeminiModels.fetchedAtMs < MODEL_CACHE_TTL_MS && env === process.env) {
    return cachedGeminiModels;
  }

  const fallbackLive = [
    String(env.GEMINI_LIVE_MODEL || '').trim(),
    'models/gemini-2.5-flash-native-audio-preview-12-2025',
    'models/gemini-2.5-flash-native-audio-preview-09-2025',
    'models/gemini-live-2.5-flash-preview',
    'models/gemini-3.8-live',
    'models/gemini-4-live',
  ].filter(Boolean);

  const fallbackTts = [
    String(env.GEMINI_TTS_MODEL || '').trim(),
    'models/gemini-2.5-flash-preview-tts',
    'models/gemini-2.5-pro-preview-tts',
    'models/gemini-2.5-flash',
  ].filter(Boolean);

  try {
    const res = await fetchImpl(`https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key=${encodeURIComponent(apiKey)}`, {
      method: 'GET',
      signal: AbortSignal.timeout(5000),
    });
    if (!res.ok) {
      return { liveModels: fallbackLive, ttsModels: fallbackTts };
    }
    const data = await res.json();
    const models = Array.isArray(data?.models) ? data.models : [];

    const bidi = models
      .filter((m) => Array.isArray(m.supportedGenerationMethods) && m.supportedGenerationMethods.includes('bidiGenerateContent'))
      .map((m) => m.name)
      .sort((a, b) => {
        const score = (n) => (n.includes('3.1-flash-live') ? 5 : 0) + (n.includes('native-audio-latest') ? 4 : 0) + (n.includes('native-audio') ? 2 : 0) + (n.includes('live') ? 2 : 0);
        return score(b) - score(a);
      });

    const tts = models
      .filter((m) => Array.isArray(m.supportedGenerationMethods) && m.supportedGenerationMethods.includes('generateContent') && /tts/i.test(m.name))
      .map((m) => m.name)
      .sort((a, b) => (a.includes('flash') ? -1 : b.includes('flash') ? 1 : 0));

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

export async function createGeminiLiveSession(
  { voiceProfile = 'calm_female', voicePersona = 'warm_friend', languageStyle = 'english', isDeviceLocked = false, libraryHints = [] } = {},
  { env = process.env, fetchImpl = fetch, nowFn = () => Date.now() } = {},
) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, statusCode: 501, error: 'GEMINI_API_KEY is not configured for Live Voice.' };
  }

  const { liveModels } = await discoverGeminiVoiceModels({ env, fetchImpl, nowFn });
  const targetModel = liveModels[0] || 'models/gemini-2.5-flash-native-audio-preview-12-2025';
  const voiceName = resolveGeminiVoiceName(voiceProfile);
  const now = nowFn();
  const expireTime = new Date(now + 20 * 60 * 1000).toISOString();
  const newSessionExpireTime = new Date(now + 2 * 60 * 1000).toISOString();

  const systemInstructionText = buildVoiceSystemInstruction({
    voicePersona,
    languageStyle,
    isDeviceLocked,
    libraryHints,
  });

  const liveTools = [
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

  const tryCreateToken = async (includeFullSetupConstraint, includeBasicConstraint) => {
    const payload = {
      uses: 1,
      expireTime,
      newSessionExpireTime,
    };
    if (includeFullSetupConstraint) {
      payload.bidiGenerateContentSetup = {
        model: targetModel,
        generationConfig: {
          responseModalities: ['AUDIO'],
          speechConfig: {
            voiceConfig: { prebuiltVoiceConfig: { voiceName } },
          },
          ...(targetModel.includes('2.5') ? { thinkingConfig: { thinkingBudget: 0 } } : {}),
        },
        systemInstruction: { parts: [{ text: systemInstructionText }] },
        tools: liveTools,
        inputAudioTranscription: {},
        outputAudioTranscription: {},
      };
    } else if (includeBasicConstraint) {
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

  let res = await tryCreateToken(true, false);
  let usedConstraintLevel = 'full';
  if (!res.ok && res.status === 400) {
    res = await tryCreateToken(false, true);
    usedConstraintLevel = 'basic';
  }
  if (!res.ok && res.status === 400) {
    res = await tryCreateToken(false, false);
    usedConstraintLevel = 'unconstrained';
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

async function synthesizeWithGeminiTts({ cleanText, voiceProfile, languageStyle, env, fetchImpl }) {
  const apiKey = String(env.GEMINI_API_KEY || '').trim();
  if (!apiKey) return null;

  const { ttsModels } = await discoverGeminiVoiceModels({ env, fetchImpl });
  const voiceName = resolveGeminiVoiceName(voiceProfile);
  const langLabel = languageStyle === 'hindi'
    ? 'natural conversational Hindi'
    : languageStyle === 'hinglish'
      ? 'natural Indian English and conversational Hinglish'
      : 'warm, clear neutral Indian English';

  const styledPrompt = `Speak naturally in ${langLabel}, with conversational pacing and crisp enunciation (avoid robotic announcements): ${cleanText}`;

  for (const modelPath of ttsModels.slice(0, 3)) {
    const cleanModel = modelPath.replace(/^models\//, '');
    const res = await fetchImpl(
      `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:generateContent?key=${encodeURIComponent(apiKey)}`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        signal: AbortSignal.timeout(12000),
        body: JSON.stringify({
          contents: [{ role: 'user', parts: [{ text: styledPrompt }] }],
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
}

export async function synthesizeCloudSpeech(
  { text, voiceProfile = 'calm_female', speechRate = 1.0, languageStyle = 'english' },
  { env = process.env, fetchImpl = fetch } = {},
) {
  const cleanText = String(text || '').trim();
  if (!cleanText) {
    return { ok: false, statusCode: 400, error: 'Missing text' };
  }

  const preferred = String(env.VOICE_TTS_PROVIDER || 'auto').trim().toLowerCase();
  const elevenKey = String(env.ELEVENLABS_API_KEY || '').trim();
  const cartesiaKey = String(env.CARTESIA_API_KEY || '').trim();
  const openAiKey = String(env.OPENAI_API_KEY || '').trim();
  const geminiKey = String(env.GEMINI_API_KEY || '').trim();

  const tryProvider = async (id) => {
    if (id === 'elevenlabs' && elevenKey) {
      const voiceId = String(env.ELEVENLABS_VOICE_ID || '21m00Tcm4TlvDq8ikWAM').trim();
      const modelId = String(env.ELEVENLABS_TTS_MODEL || 'eleven_flash_v2_5').trim();
      const res = await fetchImpl(
        `https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(voiceId)}/stream?optimize_streaming_latency=3&output_format=pcm_24000`,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'xi-api-key': elevenKey },
          signal: AbortSignal.timeout(10000),
          body: JSON.stringify({ text: cleanText, model_id: modelId }),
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
      const modelId = String(env.CARTESIA_MODEL || 'sonic-3').trim();
      const res = await fetchImpl('https://api.cartesia.ai/tts/bytes', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-API-Key': cartesiaKey,
          'Cartesia-Version': '2024-06-10',
        },
        signal: AbortSignal.timeout(10000),
        body: JSON.stringify({
          model_id: modelId,
          transcript: cleanText,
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

    if (id === 'openai' && openAiKey) {
      const voice = voiceProfile.includes('male') ? 'onyx' : 'nova';
      const res = await fetchImpl('https://api.openai.com/v1/audio/speech', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${openAiKey}` },
        signal: AbortSignal.timeout(10000),
        body: JSON.stringify({
          model: String(env.OPENAI_TTS_MODEL || 'gpt-4o-mini-tts').trim(),
          voice,
          input: cleanText,
          response_format: 'mp3',
          speed: Math.max(0.75, Math.min(1.5, Number(speechRate) || 1.0)),
        }),
      });
      if (res.ok) {
        const buf = Buffer.from(await res.arrayBuffer());
        return {
          ok: true,
          statusCode: 200,
          provider: 'openai (gpt-4o-mini-tts)',
          contentType: 'audio/mpeg',
          audioBuffer: buf,
        };
      }
    }

    if (id === 'gemini' && geminiKey) {
      return synthesizeWithGeminiTts({ cleanText, voiceProfile, languageStyle, env, fetchImpl });
    }
    return null;
  };

  const order = preferred !== 'auto'
    ? [preferred, 'elevenlabs', 'cartesia', 'gemini', 'openai'].filter((v, i, a) => a.indexOf(v) === i)
    : ['elevenlabs', 'cartesia', 'gemini', 'openai'];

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

/**
 * Low-latency progressive PCM streaming (24kHz, 16-bit LE mono) via ElevenLabs or Gemini SSE.
 * Calls onPcmChunk(Buffer) immediately as audio chunks arrive so Android AudioTrack starts
 * playing without waiting for the entire sentence to finish generating.
 */
export async function synthesizeCloudSpeechStream(
  { text, voiceProfile = 'calm_female', speechRate = 1.0, languageStyle = 'english', onPcmChunk, onMeta },
  { env = process.env, fetchImpl = fetch } = {},
) {
  const cleanText = String(text || '').trim();
  if (!cleanText) {
    return { ok: false, statusCode: 400, error: 'Missing text' };
  }

  const elevenKey = String(env.ELEVENLABS_API_KEY || '').trim();
  const preferred = String(env.VOICE_TTS_PROVIDER || 'auto').trim().toLowerCase();

  if (elevenKey && (preferred === 'auto' || preferred === 'elevenlabs')) {
    const voiceId = String(env.ELEVENLABS_VOICE_ID || '21m00Tcm4TlvDq8ikWAM').trim();
    const modelId = String(env.ELEVENLABS_TTS_MODEL || 'eleven_flash_v2_5').trim();
    const res = await fetchImpl(
      `https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(voiceId)}/stream?optimize_streaming_latency=4&output_format=pcm_24000`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'xi-api-key': elevenKey },
        signal: AbortSignal.timeout(15000),
        body: JSON.stringify({ text: cleanText, model_id: modelId }),
      },
    );
    if (res.ok && res.body) {
      onMeta?.({ provider: `elevenlabs (${modelId})`, sampleRate: 24000 });
      const reader = res.body.getReader();
      let residual = null;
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
          if (buf.length > 0) onPcmChunk(buf);
        }
      }
      return { ok: true, provider: `elevenlabs (${modelId})`, sampleRate: 24000 };
    }
  }

  const geminiKey = String(env.GEMINI_API_KEY || '').trim();
  if (geminiKey && (preferred === 'auto' || preferred === 'gemini')) {
    const { ttsModels } = await discoverGeminiVoiceModels({ env, fetchImpl });
    const voiceName = resolveGeminiVoiceName(voiceProfile);
    const langLabel = languageStyle === 'hindi'
      ? 'natural conversational Hindi'
      : languageStyle === 'hinglish'
        ? 'natural Indian English and conversational Hinglish'
        : 'warm, clear neutral Indian English';
    const styledPrompt = `Speak naturally in ${langLabel}, with steady conversational rhythm and clear enunciation: ${cleanText}`;

    for (const modelPath of ttsModels.slice(0, 2)) {
      const cleanModel = modelPath.replace(/^models\//, '');
      const res = await fetchImpl(
        `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:streamGenerateContent?alt=sse&key=${encodeURIComponent(geminiKey)}`,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: AbortSignal.timeout(18000),
          body: JSON.stringify({
            contents: [{ role: 'user', parts: [{ text: styledPrompt }] }],
            generationConfig: {
              responseModalities: ['AUDIO'],
              speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName } } },
            },
          }),
        },
      );
      if (!res.ok || !res.body) continue;

      let sentMeta = false;
      let streamedBytes = 0;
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
                const sr = rateMatch ? Number(rateMatch[1]) || 24000 : 24000;
                if (!sentMeta) {
                  onMeta?.({ provider: `gemini_tts (${cleanModel}:${voiceName})`, sampleRate: sr });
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
        return { ok: true, provider: `gemini_tts (${cleanModel}:${voiceName})`, sampleRate: 24000 };
      }
    }
  }

  // Fallback to non-streaming buffered synthesis converted to raw PCM / WAV
  const fallback = await synthesizeCloudSpeech({ text: cleanText, voiceProfile, speechRate, languageStyle }, { env, fetchImpl });
  if (!fallback.ok) return fallback;

  if (fallback.contentType === 'audio/wav' && fallback.audioBuffer.length > 44) {
    onMeta?.({ provider: fallback.provider || 'cloud_tts', sampleRate: 24000 });
    onPcmChunk(fallback.audioBuffer.subarray(44));
    return { ok: true, provider: fallback.provider, sampleRate: 24000 };
  }
  return fallback;
}
