import { classifyHttpFailure, getProviderConfigs } from './providerRouter.js';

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

export async function synthesizeCloudSpeech(
  { text, voiceProfile = 'calm_female', speechRate = 1.0 },
  { env = process.env, fetchImpl = fetch } = {},
) {
  const cleanText = String(text || '').trim();
  if (!cleanText) {
    return { ok: false, statusCode: 400, error: 'Missing text' };
  }

  const openAiKey = String(env.OPENAI_API_KEY || '').trim();
  const elevenKey = String(env.ELEVENLABS_API_KEY || '').trim();
  const cartesiaKey = String(env.CARTESIA_API_KEY || '').trim();

  if (elevenKey) {
    const voiceId = String(env.ELEVENLABS_VOICE_ID || '21m00Tcm4TlvDq8ikWAM').trim();
    const res = await fetchImpl(`https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(voiceId)}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'xi-api-key': elevenKey,
      },
      signal: AbortSignal.timeout(10000),
      body: JSON.stringify({
        text: cleanText,
        model_id: 'eleven_flash_v2_5',
      }),
    });
    if (res.ok) {
      const buf = Buffer.from(await res.arrayBuffer());
      return { ok: true, statusCode: 200, contentType: 'audio/mpeg', audioBuffer: buf };
    }
  }

  if (cartesiaKey) {
    const voiceId = String(env.CARTESIA_VOICE_ID || 'a0e99841-438c-4a64-b679-ae501e7d6091').trim();
    const res = await fetchImpl('https://api.cartesia.ai/tts/bytes', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-API-Key': cartesiaKey,
        'Cartesia-Version': '2024-06-10',
      },
      signal: AbortSignal.timeout(10000),
      body: JSON.stringify({
        model_id: 'sonic-2',
        transcript: cleanText,
        voice: { mode: 'id', id: voiceId },
        output_format: { container: 'mp3', bit_rate: 128000, sample_rate: 44100 },
      }),
    });
    if (res.ok) {
      const buf = Buffer.from(await res.arrayBuffer());
      return { ok: true, statusCode: 200, contentType: 'audio/mpeg', audioBuffer: buf };
    }
  }

  if (openAiKey) {
    const voice = voiceProfile.includes('male') ? 'onyx' : 'nova';
    const res = await fetchImpl('https://api.openai.com/v1/audio/speech', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${openAiKey}`,
      },
      signal: AbortSignal.timeout(10000),
      body: JSON.stringify({
        model: 'gpt-4o-mini-tts',
        voice,
        input: cleanText,
        speed: Math.max(0.75, Math.min(1.5, Number(speechRate) || 1.0)),
      }),
    });
    if (res.ok) {
      const buf = Buffer.from(await res.arrayBuffer());
      return { ok: true, statusCode: 200, contentType: 'audio/mpeg', audioBuffer: buf };
    }
  }

  return {
    ok: false,
    statusCode: 501,
    error: 'Cloud TTS not configured on server; falling back to on-device TTS.',
  };
}
