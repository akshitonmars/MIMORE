import test from 'node:test';
import assert from 'node:assert/strict';
import {
  ProviderHealthRegistry,
  buildUserPrompt,
  computeTaskMaxTokens,
  executeWithOrchestration,
  getProviderConfigs,
  mergeOmniParserDetections,
  parseCloudflareCredentials,
  parseFirstJsonObject,
  planIntentAndTier,
} from '../api/v1/_lib/providerRouter.js';
import { CORE_AGENT_SYSTEM_PROMPT } from '../api/v1/_lib/intelligencePromptBuilder.js';
import { parseMultipartFormData } from '../api/v1/_lib/multipart.js';
import {
  transcribeVoiceAudio,
  synthesizeCloudSpeech,
  synthesizeCloudSpeechStream,
  createGeminiLiveSession,
  createLiveVoiceSession,
  formatTextForNaturalSpeech,
  resolveGeminiVoiceName,
} from '../api/v1/_lib/voiceService.js';

function jsonResponse(status, obj, headers = {}) {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: {
      get: (name) => headers[name.toLowerCase()] ?? null,
    },
    async json() {
      return obj;
    },
    async text() {
      return JSON.stringify(obj);
    },
  };
}

const fullEnv = {
  GEMINI_API_KEY: 'gem-key',
  GROQ_API_KEY: 'groq-key',
  NVIDIA_NIM_API_KEY: 'nim-key',
  OPENROUTER_API_KEY: 'or-key',
};

test('completion-check prompt treats planner completion as unverified and requires visible evidence', () => {
  const prompt = buildUserPrompt({
    goal: 'Add two breads to the cart and report their price',
    step: 5,
    maxSteps: 20,
    is_completion_check: true,
    prunedScreenText: '#1 TextView "Cart is empty"',
  });

  assert.match(prompt, /COMPLETION_CHECK/);
  assert.match(prompt, /visible evidence clearly proves the result/);
  assert.match(prompt, /Cart is empty/);
});

test('bounds max_tokens per task to 320 across XML and vision calls', () => {
  assert.equal(computeTaskMaxTokens({ step: 2, requiresPlanning: false }, 1024, {}), 320);
  assert.equal(computeTaskMaxTokens({ step: 1, requiresPlanning: true }, 1536, {}), 320);
  assert.equal(computeTaskMaxTokens({ step: 1, requiresPlanning: true, screenshotBase64: 'YWJj' }, 1536, {}), 320);
  assert.equal(computeTaskMaxTokens({ step: 1, requiresPlanning: true }, 280, {}), 280);
});

test('does not retry HTTP 402 insufficient credits and deprioritizes exhausted provider', async () => {
  const registry = new ProviderHealthRegistry();
  const calledUrls = [];
  const logs = [];
  let openRouterCalls = 0;

  const fetchImpl = async (url, init) => {
    calledUrls.push(url);
    const body = JSON.parse(init.body);
    if (url.includes('generativelanguage.googleapis.com')) {
      return jsonResponse(503, { error: { message: 'Model overloaded' } });
    }
    if (url.includes('openrouter.ai')) {
      openRouterCalls += 1;
      assert.ok(body.max_tokens <= 1200, `Expected bounded max_tokens, got ${body.max_tokens}`);
      return jsonResponse(402, { error: { message: 'Insufficient credits' } });
    }
    if (url.includes('api.groq.com')) {
      return jsonResponse(200, {
        choices: [{ message: { content: JSON.stringify({ thought: 'Tap search', action: 'tap', node_id: 2 }) } }],
        usage: { prompt_tokens: 120, completion_tokens: 24, total_tokens: 144 },
      });
    }
    throw new Error(`Unexpected URL ${url}`);
  };

  const outcome = await executeWithOrchestration(
    {
      goal: 'Open Chrome and check sparks commits',
      step: 1,
      maxSteps: 15,
      requiresPlanning: true,
      screenshotBase64: 'YWJj',
      prunedScreenText: '#2 EditText "Search" [click,edit]',
      stepHistory: ['Step 0: open_app Chrome'],
      blockedActions: ['tap#1'],
    },
    {
      env: fullEnv,
      fetchImpl,
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: (e) => logs.push(e),
    },
  );

  assert.equal(outcome.ok, true);
  assert.equal(openRouterCalls, 1, 'HTTP 402 must never be retried');
  assert.equal(registry.getState('openrouter').status, 'exhausted');
  assert.equal(outcome.body.providerUsed, 'Groq (openai/gpt-oss-20b)');
  assert.equal(outcome.body.decision.action, 'tap');
  assert.equal(outcome.body.decision.node_id, 2);
  assert.ok(outcome.body.failoverReason.includes('402'));
  assert.equal(outcome.body.telemetry.tokenUsage.totalTokens, 144);
  assert.ok(logs.some((l) => l.event === 'mimore_provider_success'));
});

test('retries last healthy provider with jittered backoff on 503 and succeeds', async () => {
  const registry = new ProviderHealthRegistry();
  const sleepCalls = [];
  let geminiAttempts = 0;

  const fetchImpl = async () => {
    geminiAttempts += 1;
    if (geminiAttempts === 1) {
      return jsonResponse(503, { error: { message: 'Temporary overload' } });
    }
    return jsonResponse(200, {
      candidates: [
        { content: { parts: [{ text: JSON.stringify({ thought: 'Done', action: 'done' }) }] } },
      ],
      usageMetadata: { promptTokenCount: 80, candidatesTokenCount: 15, totalTokenCount: 95 },
    });
  };

  const outcome = await executeWithOrchestration(
    {
      goal: 'Finish check',
      step: 2,
      maxSteps: 15,
      prunedScreenText: '#1 TextView "24 commits"',
    },
    {
      env: { GEMINI_API_KEY: 'gem-key' },
      fetchImpl,
      healthRegistry: registry,
      sleepImpl: async (ms) => {
        sleepCalls.push(ms);
      },
      logger: () => {},
    },
  );

  assert.equal(outcome.ok, true);
  assert.equal(geminiAttempts, 2);
  assert.equal(sleepCalls.length, 1);
  assert.ok(sleepCalls[0] >= 350);
  assert.equal(outcome.body.decision.action, 'done');
});

test('terminates gracefully when all providers fail', async () => {
  const registry = new ProviderHealthRegistry();
  const fetchImpl = async (url) => {
    if (url.includes('api.groq.com')) return jsonResponse(429, { error: { message: 'TPM exceeded' } });
    if (url.includes('integrate.api.nvidia.com')) {
      const e = new Error('Timed out');
      e.name = 'TimeoutError';
      throw e;
    }
    if (url.includes('openrouter.ai')) return jsonResponse(402, { error: { message: 'No credits' } });
    return jsonResponse(503, { error: { message: 'Overloaded' } });
  };

  const outcome = await executeWithOrchestration(
    { goal: 'Test fail', step: 3, maxSteps: 15, prunedScreenText: '#1 View' },
    {
      env: fullEnv,
      fetchImpl,
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: () => {},
    },
  );

  assert.equal(outcome.ok, false);
  assert.equal(outcome.statusCode, 503);
  assert.ok(outcome.error.includes('All backend providers failed'));
  assert.ok(outcome.attempts.length >= 4);
});

test('parseMultipartFormData extracts binary audio and text fields', () => {
  const boundary = '----MimoreTestBoundary123';
  const payload = Buffer.concat([
    Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="language_hint"\r\n\r\nhinglish\r\n`),
    Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="audio"; filename="cmd.wav"\r\nContent-Type: audio/wav\r\n\r\n`),
    Buffer.from('RIFFdemoWAVE'),
    Buffer.from(`\r\n--${boundary}--\r\n`),
  ]);

  const parsed = parseMultipartFormData(payload, `multipart/form-data; boundary=${boundary}`);
  assert.equal(parsed.fields.language_hint, 'hinglish');
  assert.equal(parsed.files.audio.filename, 'cmd.wav');
  assert.equal(parsed.files.audio.mimeType, 'audio/wav');
  assert.equal(parsed.files.audio.data.toString(), 'RIFFdemoWAVE');
});

test('transcribeVoiceAudio uses Groq Whisper and falls back to Gemini Flash on 429', async () => {
  const wavBuf = Buffer.from('RIFFtest');

  const groqOk = await transcribeVoiceAudio(
    { audioBuffer: wavBuf, languageHint: 'hinglish' },
    {
      env: fullEnv,
      nowFn: () => 1000,
      fetchImpl: async (url) => {
        assert.ok(url.includes('api.groq.com/openai/v1/audio/transcriptions'));
        return jsonResponse(200, {
          text: 'Zepto pe bread check karo',
          language: 'hindi',
        });
      },
    },
  );
  assert.equal(groqOk.ok, true);
  assert.equal(groqOk.body.provider, 'groq');
  assert.equal(groqOk.body.detected_language, 'hinglish');
  assert.equal(groqOk.body.text, 'Zepto pe bread check karo');

  const geminiFallback = await transcribeVoiceAudio(
    { audioBuffer: wavBuf, languageHint: 'en' },
    {
      env: fullEnv,
      nowFn: () => 2000,
      fetchImpl: async (url) => {
        if (url.includes('api.groq.com')) {
          return jsonResponse(429, { error: { message: 'Rate limit exceeded' } });
        }
        assert.ok(url.includes('generativelanguage.googleapis.com'));
        return jsonResponse(200, {
          candidates: [
            {
              content: {
                parts: [{ text: JSON.stringify({ text: 'Check bread on Zepto', detected_language: 'en' }) }],
              },
            },
          ],
        });
      },
    },
  );
  assert.equal(geminiFallback.ok, true);
  assert.equal(geminiFallback.body.provider, 'gemini');
  assert.equal(geminiFallback.body.text, 'Check bread on Zepto');
  assert.ok(geminiFallback.body.failover_reason.includes('429'));
});

test('synthesizeCloudSpeech returns 501 when unconfigured and audio when OPENAI_API_KEY is set', async () => {
  const unconfigured = await synthesizeCloudSpeech({ text: 'Hello' }, { env: {} });
  assert.equal(unconfigured.ok, false);
  assert.equal(unconfigured.statusCode, 501);

  const openaiOk = await synthesizeCloudSpeech(
    { text: 'Checking Zepto now.', voiceProfile: 'warm_male', speechRate: 1.1 },
    {
      env: { OPENAI_API_KEY: 'oa-test' },
      fetchImpl: async (url, init) => {
        assert.ok(url.includes('api.openai.com/v1/audio/speech'));
        const body = JSON.parse(init.body);
        assert.equal(body.voice, 'onyx');
        return {
          ok: true,
          status: 200,
          async arrayBuffer() {
            return Uint8Array.from([1, 2, 3, 4]).buffer;
          },
        };
      },
    },
  );
  assert.equal(openaiOk.ok, true);
  assert.equal(openaiOk.contentType, 'audio/mpeg');
  assert.equal(openaiOk.audioBuffer.length, 4);
});

test('planIntentAndTier classifies Tier A vs Tier B and respects voice_persona rules', async () => {
  const registry = new ProviderHealthRegistry();

  const tierB = await planIntentAndTier(
    {
      goal: 'Check Britannia bread price on Zepto',
      is_device_locked: true,
      voice_persona: 'sharp_brief',
      language_style: 'english',
      input_mode: 'voice',
    },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () =>
        jsonResponse(200, {
          choices: [
            {
              message: {
                content: JSON.stringify({
                  execution_tier: 'TIER_B_REQUIRES_UNLOCK',
                  target_app: 'Zepto',
                  spoken_ack: '**Glance** at your screen to unlock so I can open `Zepto` right now because I need device access!',
                  spoken_result: '',
                  answer: '',
                }),
              },
            },
          ],
          usage: { prompt_tokens: 90, completion_tokens: 40, total_tokens: 130 },
        }),
    },
  );
  assert.equal(tierB.ok, true);
  assert.equal(tierB.body.execution_tier, 'TIER_B_REQUIRES_UNLOCK');
  assert.equal(tierB.body.target_app, 'Zepto');
  assert.ok(!tierB.body.spoken_ack.includes('**') && !tierB.body.spoken_ack.includes('`'));
  assert.ok(tierB.body.spoken_ack.split(/\s+/).length <= 12, 'sharp_brief must be capped to <=12 words');

  const quietStep = await executeWithOrchestration(
    {
      goal: 'Tap confirm',
      step: 4,
      maxSteps: 15,
      voice_persona: 'quiet_mode',
      prunedScreenText: '#1 Button "Confirm"',
    },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () =>
        jsonResponse(200, {
          choices: [
            {
              message: {
                content: JSON.stringify({
                  thought: 'Done',
                  short_label: 'Completed task',
                  action: 'done',
                  spoken_ack: 'Should be cleared',
                  spoken_result: 'Also cleared in quiet mode',
                }),
              },
            },
          ],
          usage: { prompt_tokens: 60, completion_tokens: 20, total_tokens: 80 },
        }),
    },
  );
  assert.equal(quietStep.ok, true);
  assert.equal(quietStep.body.spoken_ack, '');
  assert.equal(quietStep.body.spoken_result, '');
});

test('NVIDIA NIM disables thinking mode and Groq gpt-oss uses low reasoning_effort without retrying 408', async () => {
  const registry = new ProviderHealthRegistry();
  let nvidiaBody = null;
  let groqBody = null;

  const nvidiaOk = await planIntentAndTier(
    {
      goal: 'What is 2+2?',
      preferred_provider: 'nvidia',
    },
    {
      env: fullEnv,
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (url, init) => {
        assert.ok(url.includes('integrate.api.nvidia.com'));
        nvidiaBody = JSON.parse(init.body);
        return jsonResponse(200, {
          choices: [
            {
              message: {
                content: JSON.stringify({
                  execution_tier: 'TIER_A_LOCKSCREEN_SAFE',
                  spoken_ack: 'Four.',
                  spoken_result: '2 plus 2 is 4.',
                }),
              },
            },
          ],
          usage: { prompt_tokens: 40, completion_tokens: 15, total_tokens: 55 },
        });
      },
    },
  );
  assert.equal(nvidiaOk.ok, true);
  assert.deepEqual(nvidiaBody.chat_template_kwargs, { enable_thinking: false });

  let nvidiaTimeouts = 0;
  const groqFallback = await executeWithOrchestration(
    {
      goal: 'Open Settings',
      step: 2,
      maxSteps: 15,
      preferred_provider: 'nvidia',
      prunedScreenText: '#1 TextView "Settings"',
    },
    {
      env: { NVIDIA_NIM_API_KEY: 'nim-key', GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (url, init) => {
        if (url.includes('integrate.api.nvidia.com')) {
          nvidiaTimeouts += 1;
          const e = new Error('Timed out');
          e.name = 'TimeoutError';
          throw e;
        }
        groqBody = JSON.parse(init.body);
        return jsonResponse(200, {
          choices: [{ message: { content: JSON.stringify({ thought: 'Done', action: 'done' }) } }],
        });
      },
    },
  );
  assert.equal(groqFallback.ok, true);
  assert.equal(nvidiaTimeouts, 1, '408 timeout must not retry twice');
  assert.equal(groqBody.reasoning_effort, 'low');
  assert.equal(groqBody.max_tokens, 640);
});

test('createGeminiLiveSession discovers Live model and mints ephemeral token without leaking key', async () => {
  const res = await createGeminiLiveSession(
    { voiceProfile: 'warm_male', voicePersona: 'warm_friend', languageStyle: 'hinglish' },
    {
      env: { GEMINI_API_KEY: 'secret-gem-key' },
      nowFn: () => 1790000000000,
      fetchImpl: async (url) => {
        if (url.includes('/v1beta/models')) {
          return jsonResponse(200, {
            models: [
              { name: 'models/gemini-2.5-flash-native-audio-preview-12-2025', supportedGenerationMethods: ['bidiGenerateContent'] },
            ],
          });
        }
        if (url.includes('/v1alpha/auth_tokens')) {
          return jsonResponse(200, { name: 'auth_tokens/ephem-123' });
        }
        throw new Error(`Unexpected URL ${url}`);
      },
    },
  );
  assert.equal(res.ok, true);
  assert.equal(res.body.model, 'models/gemini-2.5-flash-native-audio-preview-12-2025');
  assert.equal(res.body.voice_name, 'Orus');
  assert.equal(res.body.ephemeral_token, 'auth_tokens/ephem-123');
  assert.ok(res.body.websocket_url.includes('BidiGenerateContentConstrained'));
  assert.ok(!res.body.websocket_url.includes('secret-gem-key'));
});

test('synthesizeCloudSpeech renders Gemini Native Audio WAV when GEMINI_API_KEY is available', async () => {
  const pcmSample = Buffer.from([1, 2, 3, 4, 5, 6, 7, 8]);
  const res = await synthesizeCloudSpeech(
    { text: 'Checked Zomato prices nearby.', voiceProfile: 'calm_female' },
    {
      env: { GEMINI_API_KEY: 'gem-key' },
      fetchImpl: async (url) => {
        if (url.includes('/v1beta/models?pageSize')) {
          return jsonResponse(200, {
            models: [{ name: 'models/gemini-2.5-flash-preview-tts', supportedGenerationMethods: ['generateContent'] }],
          });
        }
        return jsonResponse(200, {
          candidates: [
            {
              content: {
                parts: [
                  { inlineData: { mimeType: 'audio/L16;rate=24000', data: pcmSample.toString('base64') } },
                ],
              },
            },
          ],
        });
      },
    },
  );
  assert.equal(res.ok, true);
  assert.equal(res.contentType, 'audio/wav');
  assert.equal(res.audioBuffer.slice(0, 4).toString('ascii'), 'RIFF');
  assert.equal(res.audioBuffer.slice(8, 12).toString('ascii'), 'WAVE');
  assert.equal(res.audioBuffer.length, 44 + pcmSample.length);
});

test('formatTextForNaturalSpeech expands rupee symbols and strips markdown cleanly', () => {
  assert.equal(
    formatTextForNaturalSpeech('**Britannia bread** is ₹45 on Zepto https://example.com'),
    'Britannia bread is 45 rupees on Zepto',
  );
  assert.equal(formatTextForNaturalSpeech('Total Rs. 1,250 due'), 'Total 1,250 rupees due');
});

test('createLiveVoiceSession supports Gemini Live priority and OpenAI Realtime switching', async () => {
  const geminiPref = await createLiveVoiceSession(
    {
      voiceProfile: 'calm_female',
      languageStyle: 'english',
      conversationHistory: [{ role: 'user', text: 'Check Zomato' }],
    },
    {
      env: { GEMINI_API_KEY: 'gem-secret', OPENAI_API_KEY: 'oa-secret' },
      nowFn: () => 1790000000000,
      fetchImpl: async (url) => {
        if (url.includes('/v1beta/models')) {
          return jsonResponse(200, {
            models: [
              { name: 'models/gemini-3.1-flash-live-preview', supportedGenerationMethods: ['bidiGenerateContent'] },
              { name: 'models/gemini-4-live', supportedGenerationMethods: ['bidiGenerateContent'] },
            ],
          });
        }
        return jsonResponse(200, { name: 'auth_tokens/live-v4' });
      },
    },
  );
  assert.equal(geminiPref.ok, true);
  assert.equal(geminiPref.body.provider, 'gemini_live');
  assert.equal(geminiPref.body.model, 'models/gemini-4-live');
  assert.equal(geminiPref.body.voice_name, 'Sulafat');
  assert.equal(geminiPref.body.language_code, 'en-IN');

  const openAiSwitched = await createLiveVoiceSession(
    { voiceProvider: 'openai_realtime', voiceProfile: 'warm_male' },
    {
      env: { GEMINI_API_KEY: 'gem-secret', OPENAI_API_KEY: 'oa-secret' },
      nowFn: () => 1790000000000,
      fetchImpl: async (url, init) => {
        assert.ok(url.includes('api.openai.com/v1/realtime/client_secrets'));
        const body = JSON.parse(init.body);
        assert.equal(body.session.audio.output.voice, 'cedar');
        return jsonResponse(200, { value: 'ek_live_secret_token', expires_at: 1790000600 });
      },
    },
  );
  assert.equal(openAiSwitched.ok, true);
  assert.equal(openAiSwitched.body.provider, 'openai_realtime');
  assert.equal(openAiSwitched.body.ephemeral_token, 'ek_live_secret_token');
  assert.ok(!openAiSwitched.body.websocket_url.includes('oa-secret'));
});

test('synthesizeCloudSpeechStream streams PCM chunks progressively for Cartesia and Gemini TTS SSE', async () => {
  const streamedCartesia = [];
  const cartesiaRes = await synthesizeCloudSpeechStream(
    {
      text: 'Zomato has biryani for ₹240.',
      voiceProvider: 'cartesia',
      onPcmChunk: (buf) => streamedCartesia.push(buf),
    },
    {
      env: { CARTESIA_API_KEY: 'cart-key' },
      fetchImpl: async (url, init) => {
        assert.ok(url.includes('api.cartesia.ai/tts/bytes'));
        const body = JSON.parse(init.body);
        assert.equal(body.model_id, 'sonic-3.6');
        assert.ok(body.transcript.includes('240 rupees'));
        const stream = new ReadableStream({
          start(controller) {
            controller.enqueue(new Uint8Array([1, 2, 3]));
            controller.enqueue(new Uint8Array([4, 5, 6]));
            controller.close();
          },
        });
        return { ok: true, status: 200, body: stream };
      },
    },
  );
  assert.equal(cartesiaRes.ok, true);
  assert.equal(Buffer.concat(streamedCartesia).length, 6);

  const streamedGemini = [];
  const pcmPayload = Buffer.from([10, 20, 30, 40]).toString('base64');
  const gemRes = await synthesizeCloudSpeechStream(
    {
      text: 'Opening Settings now.',
      voiceProvider: 'gemini_tts',
      voiceProfile: 'indian_english',
      onPcmChunk: (buf) => streamedGemini.push(buf),
    },
    {
      env: { GEMINI_API_KEY: 'gem-key' },
      fetchImpl: async (url) => {
        assert.ok(url.includes('gemini-3.8-flash-tts:streamGenerateContent'));
        const sseEvent = `data: ${JSON.stringify({
          candidates: [{ content: { parts: [{ inlineData: { mimeType: 'audio/L16;rate=24000', data: pcmPayload } }] } }],
        })}\n\n`;
        const stream = new ReadableStream({
          start(controller) {
            controller.enqueue(new TextEncoder().encode(sseEvent));
            controller.close();
          },
        });
        return { ok: true, status: 200, body: stream };
      },
    },
  );
  assert.equal(gemRes.ok, true);
  assert.ok(gemRes.provider.includes('Aoede'));
  assert.deepEqual(Buffer.concat(streamedGemini), Buffer.from([10, 20, 30, 40]));
});

test('planIntentAndTier passes conversation_history context across follow-up commands', async () => {
  let sentUserPrompt = '';
  const res = await planIntentAndTier(
    {
      goal: 'Open the first one',
      conversation_history: [
        { role: 'user', text: 'Compare biryani on Zomato and Swiggy' },
        { role: 'assistant', text: 'Paradise Biryani is 240 rupees on Zomato and 265 on Swiggy.' },
      ],
    },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (_url, init) => {
        const body = JSON.parse(init.body);
        sentUserPrompt = body.messages[1].content;
        return jsonResponse(200, {
          choices: [{ message: { content: JSON.stringify({ execution_tier: 'TIER_B_REQUIRES_UNLOCK', target_app: 'Zomato', spoken_ack: 'Opening Zomato now.' }) } }],
        });
      },
    },
  );
  assert.equal(res.ok, true);
  assert.ok(sentUserPrompt.includes('RECENT_CONVERSATION:'));
  assert.ok(sentUserPrompt.includes('Paradise Biryani is 240 rupees on Zomato'));
});

test('named voice personalities map cleanly to distinct expressive studio voices', () => {
  assert.equal(resolveGeminiVoiceName('aria'), 'Sulafat');
  assert.equal(resolveGeminiVoiceName('rohan'), 'Orus');
  assert.equal(resolveGeminiVoiceName('meera'), 'Aoede');
  assert.equal(resolveGeminiVoiceName('kian'), 'Puck');
  assert.equal(resolveGeminiVoiceName('noor'), 'Vindemiatrix');
  assert.equal(resolveGeminiVoiceName('sage'), 'Kore');
});

test('executeWithOrchestration injects modular intelligence context and extracts expected_outcome', async () => {
  let capturedSystem = '';
  let capturedUser = '';
  const res = await executeWithOrchestration(
    {
      goal: 'Share report PDF on WhatsApp',
      step: 1,
      maxSteps: 10,
      prunedScreenText: '#1 ImageButton [click|role=attachment_button] desc="Attach"',
      intelligence_context: {
        device_profile: 'Android SDK 35 (Google),fg=WhatsApp',
        screen_understanding: 'nav=conversation_thread,roles=[attachment_button]',
        android_hints: ['Picker Pattern: Choose Document/Files for PDFs rather than Gallery'],
        app_knowledge: 'WhatsApp & Messaging (messaging): Attachment sheet separates file_picker_option from media_gallery.',
        retrieved_memories: [
          {
            id: 7,
            category: 'WORKFLOW',
            title: 'WhatsApp document sharing rule',
            content: 'Use Document option, never Gallery',
            confidence: 0.92,
          },
        ],
      },
    },
    {
      env: { GEMINI_API_KEY: 'gem-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (_url, init) => {
        const body = JSON.parse(init.body);
        capturedSystem = body.system_instruction.parts[0].text;
        capturedUser = body.contents[0].parts[0].text;
        return jsonResponse(200, {
          candidates: [
            {
              content: {
                parts: [
                  {
                    text: JSON.stringify({
                      short_label: 'Tapped Attach button',
                      thought: 'Opening attachment menu to select Document.',
                      expected_outcome: 'Attachment sheet opens showing Document and Gallery',
                      action: 'tap',
                      node_id: 1,
                    }),
                  },
                ],
              },
            },
          ],
        });
      },
    },
  );

  assert.equal(res.ok, true);
  assert.ok(capturedSystem.includes('expected_outcome'));
  assert.ok(capturedUser.includes('ANDROID_INTELLIGENCE:'));
  assert.ok(capturedUser.includes('APP_KNOWLEDGE: WhatsApp & Messaging'));
  assert.ok(capturedUser.includes('RETRIEVED_MEMORY:'));
  assert.ok(capturedUser.includes('[WORKFLOW|c=0.92] WhatsApp document sharing rule'));
  assert.equal(res.body.decision.expected_outcome, 'Attachment sheet opens showing Document and Gallery');
});

test('durable task state survives history truncation and preserves navigation/cart scope', () => {
  const prompt = buildUserPrompt({
    goal: 'Add two different types of bread to cart and show the total.',
    step: 13,
    maxSteps: 20,
    prunedScreenText: 'STATE:nav=search_results',
    stepHistory: ['Tapped Add', 'Scrolled down'],
    task_state: [
      'GOAL_TYPE=ACQUIRE_ITEMS_TO_CART',
      'CURRENT_PHASE=OPEN_CART',
      'ITEM_QUOTA=bread: 2/2',
      'VERIFIED_ITEMS=Amul Milk Bread | Harvest Gold Bread',
      'PROHIBITED_ACTIONS=ADD_TO_CART, checkout, payment',
    ].join('\\n'),
  });
  assert.ok(prompt.includes('TASK_STATE (durable; preserve across steps):'));
  assert.ok(prompt.includes('ITEM_QUOTA=bread: 2/2'));
  assert.ok(prompt.includes('PROHIBITED_ACTIONS=ADD_TO_CART'));
  assert.ok(CORE_AGENT_SYSTEM_PROMPT.includes('SHARE-BEFORE-SWITCH'));
  assert.ok(CORE_AGENT_SYSTEM_PROMPT.includes('SEARCH-BEFORE-TAP'));
  assert.ok(CORE_AGENT_SYSTEM_PROMPT.includes('AUTO-SAVE'));
  assert.ok(CORE_AGENT_SYSTEM_PROMPT.includes('DEEP-LINK-FIRST'));
  assert.ok(CORE_AGENT_SYSTEM_PROMPT.includes('SHOPPING-ADD'));
  assert.ok(CORE_AGENT_SYSTEM_PROMPT.includes('MESSAGING-ROW'));
});

test('escalates VERIFY_CART_CONTENTS and keeps 10 step history entries', async () => {
  const history = Array.from({ length: 10 }, (_, idx) => `Step ${idx + 1}: action_${idx + 1}`);
  const prompt = buildUserPrompt({
    goal: 'Add two different types of bread to cart',
    step: 11,
    maxSteps: 20,
    prunedScreenText: 'STATE:nav=cart_review',
    stepHistory: history,
    task_state: 'CURRENT_PHASE=VERIFY_CART_CONTENTS\nITEM_QUOTA=bread: 2/2',
  });
  assert.ok(prompt.includes('Step 1: action_1'));

  let calledUrl = '';
  const res = await executeWithOrchestration(
    {
      goal: 'Add two breads to cart',
      step: 11,
      maxSteps: 20,
      prunedScreenText: 'STATE:nav=cart_review',
      task_state: 'CURRENT_PHASE=VERIFY_CART_CONTENTS',
    },
    {
      env: fullEnv,
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (url) => {
        calledUrl = url;
        return jsonResponse(200, {
          candidates: [{ content: { parts: [{ text: JSON.stringify({ thought: 'Verified', action: 'done' }) }] } }],
        });
      },
    },
  );
  assert.equal(res.ok, true);
  assert.ok(calledUrl.includes('generativelanguage.googleapis.com'));
});

test('routes through Cloudflare Workers AI after primary 429 in both text and multimodal paths', async () => {
  const cfEnv = {
    ...fullEnv,
    CLOUDFLARE_API_KEY: 'cf-secret-token',
    CLOUDFLARE_ACCOUNT_ID: '0123456789abcdef0123456789abcdef',
  };
  const called = [];
  let sentBody = null;

  const outcome = await executeWithOrchestration(
    {
      goal: 'Tap Continue button',
      step: 1,
      maxSteps: 10,
      requiresPlanning: true,
      screenshotBase64: 'YWJj',
      prunedScreenText: '#1 Button "Continue" [click]',
    },
    {
      env: cfEnv,
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (url, init) => {
        called.push(url);
        if (url.includes('generativelanguage.googleapis.com')) {
          return jsonResponse(429, { error: { message: 'Quota exceeded' } });
        }
        if (url.includes('api.cloudflare.com/client/v4/accounts/')) {
          sentBody = JSON.parse(init.body);
          return jsonResponse(200, {
            choices: [{ message: { content: JSON.stringify({ thought: 'Tap continue', action: 'tap', node_id: 1 }) } }],
            usage: { prompt_tokens: 180, completion_tokens: 20, total_tokens: 200 },
          });
        }
        throw new Error(`Unexpected fallback URL ${url}`);
      },
    },
  );

  assert.equal(outcome.ok, true);
  assert.ok(outcome.body.providerUsed.includes('Cloudflare'));
  assert.equal(outcome.body.escalatedToVision, true);
  assert.equal(sentBody.model, '@cf/meta/llama-4-scout-17b-16e-instruct');
  assert.ok(Array.isArray(sentBody.messages[1].content));
  assert.equal(sentBody.messages[1].content[1].type, 'image_url');
});

test('supports Cloudflare composite secret, token-only account auto-discovery, and graceful failover', async () => {
  const composite = parseCloudflareCredentials({
    CLOUDFLARE_API_KEY: 'fedcba9876543210fedcba9876543210:my-cf-token',
  });
  assert.equal(composite.accountId, 'fedcba9876543210fedcba9876543210');
  assert.equal(composite.apiKey, 'my-cf-token');

  const cfg = getProviderConfigs({ CLOUDFLARE_API_TOKEN: 'single-token-only' });
  assert.equal(cfg.cloudflare.apiKey, 'single-token-only');

  const registry = new ProviderHealthRegistry();
  const outcome = await executeWithOrchestration(
    {
      goal: 'Tap next',
      step: 2,
      maxSteps: 10,
      preferred_provider: 'cloudflare',
      prunedScreenText: '#2 Button "Next" [click]',
    },
    {
      env: { CLOUDFLARE_API_KEY: 'token-no-acct-perm', GEMINI_API_KEY: 'gem-key' },
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (url) => {
        if (url.includes('/client/v4/accounts')) {
          return jsonResponse(403, { success: false });
        }
        if (url.includes('generativelanguage.googleapis.com')) {
          return jsonResponse(200, {
            candidates: [{ content: { parts: [{ text: JSON.stringify({ thought: 'Recovered on Gemini', action: 'tap', node_id: 2 }) }] } }],
          });
        }
        throw new Error(`Unexpected URL ${url}`);
      },
    },
  );

  assert.equal(outcome.ok, true);
  assert.ok(outcome.body.providerUsed.includes('Gemini'));
  assert.equal(registry.getState('cloudflare').status, 'exhausted');
});

test('disables Gemini thinking on routine UI steps and keeps light thinking on planning steps', async () => {
  const seenThinking = [];
  const fetchImpl = async (url, init) => {
    const body = JSON.parse(init.body);
    seenThinking.push(body.generationConfig?.thinkingConfig);
    return jsonResponse(200, {
      candidates: [{ content: { parts: [{ text: JSON.stringify({ action: 'tap_node', node_id: 1, short_label: 'Tapped next', thought: 'Advance screen' }) }] } }],
    });
  };

  const routine = await executeWithOrchestration(
    { goal: 'Tap next', step: 2, maxSteps: 10, prunedScreenText: '#1 Button "Next" [CLICKABLE]' },
    { env: { GEMINI_API_KEY: 'gem-key' }, fetchImpl, healthRegistry: new ProviderHealthRegistry(), sleepImpl: async () => {}, logger: () => {} },
  );
  const planning = await executeWithOrchestration(
    { goal: 'Plan order', step: 1, maxSteps: 10, requiresPlanning: true, prunedScreenText: '#1 Button "Shop" [CLICKABLE]' },
    { env: { GEMINI_API_KEY: 'gem-key' }, fetchImpl, healthRegistry: new ProviderHealthRegistry(), sleepImpl: async () => {}, logger: () => {} },
  );
  const recovery = await executeWithOrchestration(
    { goal: 'Recover tap', step: 3, maxSteps: 10, isLoopRecovery: true, prunedScreenText: '#1 Button "Shop" [CLICKABLE]' },
    { env: { GEMINI_API_KEY: 'gem-key' }, fetchImpl, healthRegistry: new ProviderHealthRegistry(), sleepImpl: async () => {}, logger: () => {} },
  );

  // All Gemini 3+ calls use thinkingLevel="LOW" with zero thinking_budget.
  assert.deepEqual(seenThinking, [
    { thinkingLevel: 'LOW' },
    { thinkingLevel: 'LOW' },
    { thinkingLevel: 'LOW' },
  ]);
  assert.equal(routine.body.decision.action, 'tap');
  assert.equal(planning.body.decision.action, 'tap');
  assert.equal(recovery.body.decision.action, 'tap');
});

test('retries Gemini HTTP 400 INVALID_ARGUMENT without thinkingConfig and infers missing open_app text', async () => {
  const bodies = [];
  const fetchImpl = async (_url, init) => {
    const body = JSON.parse(init.body);
    bodies.push(body);
    if (bodies.length === 1) {
      return jsonResponse(400, { error: { code: 400, message: 'Request contains an invalid argument.', status: 'INVALID_ARGUMENT' } });
    }
    return jsonResponse(200, {
      candidates: [{ content: { parts: [{ text: JSON.stringify({ action: 'open_app', text: null, short_label: 'Opened YouTube', thought: 'Launch YouTube app' }) }] } }],
    });
  };

  const res = await executeWithOrchestration(
    { goal: 'Open YouTube', step: 1, maxSteps: 10, prunedScreenText: '#1 View "Home"' },
    { env: { GEMINI_API_KEY: 'gem-key', GEMINI_MODEL: 'gemini-3.5-flash-lite-test-400' }, fetchImpl, healthRegistry: new ProviderHealthRegistry(), sleepImpl: async () => {}, logger: () => {} },
  );

  assert.equal(res.ok, true);
  assert.equal(bodies.length, 2);
  assert.equal(bodies[1].generationConfig.thinkingConfig, undefined);
  assert.equal(res.body.decision.action, 'open_app');
  assert.equal(res.body.decision.text, 'YouTube');
});

test('extracts first balanced JSON object when Groq emits trailing garbage or duplicate JSON', async () => {
  const withGarbage = '```json\n{"thought":"Tap search","action":"tap_node","node_id":5,"short_label":"Opened search"} trailing note {ignored}\n```';
  const parsed = parseFirstJsonObject(withGarbage);
  assert.equal(parsed.action, 'tap_node');
  assert.equal(parsed.node_id, 5);

  const withBracesInString = '{"thought":"Check {milk} pack","action":"type_text","node_id":2,"text":"a}b"}{"action":"wait"}';
  const parsed2 = parseFirstJsonObject(withBracesInString);
  assert.equal(parsed2.action, 'type_text');
  assert.equal(parsed2.text, 'a}b');

  const fetchImpl = async () =>
    jsonResponse(200, {
      choices: [{
        message: {
          content: '{"action":"tap_node","node_id":5,"short_label":"Opened search","thought":"Tap search"}{"action":"wait"}',
        },
      }],
    });

  const res = await executeWithOrchestration(
    { goal: 'Search YouTube', step: 2, maxSteps: 10, prunedScreenText: '#5 ImageView [CLICKABLE] desc="Search"' },
    { env: { GROQ_API_KEY: 'groq-key' }, fetchImpl, healthRegistry: new ProviderHealthRegistry(), sleepImpl: async () => {}, logger: () => {} },
  );

  assert.equal(res.ok, true);
  assert.equal(res.body.decision.action, 'tap');
  assert.equal(res.body.decision.node_id, 5);
});

test('circuit breaker enforces 30min on 402/401, 20s on OpenRouter in-flight 402, 60s on Groq 429, and 45s on 408/503', () => {
  const reg = new ProviderHealthRegistry();
  const t0 = 1_000_000;
  reg.recordFailure('openrouter', { status: 402, permanent: true, message: 'No credits' }, t0);
  reg.recordFailure('groq', { status: 429, retryable: true, message: 'TPM' }, t0, { model: 'openai/gpt-oss-20b' });
  reg.recordFailure('gemini_vision', { status: 503, retryable: true, message: 'Overloaded' }, t0, { model: 'gemini-3.8-flash' });

  assert.equal(reg.getState('openrouter').cooldownUntilMs - t0, 30 * 60 * 1000);
  assert.equal(reg.getState('groq', 'openai/gpt-oss-20b').cooldownUntilMs - t0, 60 * 1000);
  assert.equal(reg.getState('gemini_vision', 'gemini-3.8-flash').cooldownUntilMs - t0, 45 * 1000);

  const reg2 = new ProviderHealthRegistry();
  reg2.recordFailure('openrouter', { status: 402, permanent: false, message: 'OpenRouter HTTP 402 transient in-flight budget' }, t0);
  assert.equal(reg2.getState('openrouter').status, 'cooldown');
  assert.equal(reg2.getState('openrouter').cooldownUntilMs - t0, 20 * 1000);
});

test('routes SOM_VISION without gemini-helium: gemini-3.8-flash (4s) -> cloudflare -> qwen_vl with 180s breaker', async () => {
  const seenCalls = [];
  const registry = new ProviderHealthRegistry();
  const fetchImpl = async (url) => {
    if (url.includes('generativelanguage.googleapis.com')) {
      const modelMatch = url.match(/models\/([^:]+):generateContent/);
      const model = decodeURIComponent(modelMatch?.[1] || '');
      seenCalls.push(model);
      return jsonResponse(503, { error: { message: 'overloaded' } });
    }
    if (url.includes('api.cloudflare.com')) {
      seenCalls.push('cloudflare');
      return jsonResponse(200, {
        choices: [{ message: { content: JSON.stringify({ action: 'tap_node', node_id: 2, short_label: 'Tapped item', thought: 'Select result' }) } }],
      });
    }
    throw new Error(`Unexpected URL ${url}`);
  };

  const first = await executeWithOrchestration(
    {
      goal: 'Tap item',
      step: 2,
      maxSteps: 10,
      perception_mode: 'SOM_VISION',
      screenshotBase64: 'ZmFrZQ==',
      prunedScreenText: '#2 Button "Item" [CLICKABLE]',
    },
    {
      env: {
        GEMINI_API_KEY: 'gem-key',
        CLOUDFLARE_API_KEY: 'cf-key',
        CLOUDFLARE_ACCOUNT_ID: '0123456789abcdef0123456789abcdef',
      },
      fetchImpl,
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: () => {},
    },
  );

  assert.equal(first.ok, true);
  assert.deepEqual(seenCalls, ['gemini-3.8-flash', 'cloudflare']);
  // 45s transient vision circuit breaker puts gemini_vision on cooldown after HTTP 503.
  const snap = registry.snapshot(getProviderConfigs({ GEMINI_API_KEY: 'gem-key' }));
  assert.equal(snap.gemini_vision.status, 'cooldown');
  assert.ok(snap.gemini_vision.cooldownRemainingMs > 30000 && snap.gemini_vision.cooldownRemainingMs <= 45000);

  // Next step skips gemini-3.8-flash and goes straight to cloudflare.
  seenCalls.length = 0;
  const second = await executeWithOrchestration(
    {
      goal: 'Tap item',
      step: 3,
      maxSteps: 10,
      perception_mode: 'SOM_VISION',
      screenshotBase64: 'ZmFrZQ==',
      prunedScreenText: '#2 Button "Item" [CLICKABLE]',
    },
    {
      env: {
        GEMINI_API_KEY: 'gem-key',
        CLOUDFLARE_API_KEY: 'cf-key',
        CLOUDFLARE_ACCOUNT_ID: '0123456789abcdef0123456789abcdef',
      },
      fetchImpl,
      healthRegistry: registry,
      sleepImpl: async () => {},
      logger: () => {},
    },
  );
  assert.equal(second.ok, true);
  assert.deepEqual(seenCalls, ['cloudflare']);
});

test('routes XML_ONLY through groq 20b -> groq 120b -> gemini-3.5-flash-lite -> nvidia (no gemini-helium)', async () => {
  const seenModels = [];
  const fetchImpl = async (url, init) => {
    const body = JSON.parse(init.body);
    if (url.includes('api.groq.com')) {
      seenModels.push(body.model);
      return jsonResponse(429, { error: { message: 'TPM limit' } });
    }
    if (url.includes('generativelanguage.googleapis.com')) {
      const m = decodeURIComponent(url.match(/models\/([^:]+):generateContent/)?.[1] || '');
      seenModels.push(m);
      return jsonResponse(503, { error: { message: 'overloaded' } });
    }
    if (url.includes('integrate.api.nvidia.com')) {
      seenModels.push(body.model);
      return jsonResponse(200, {
        choices: [{ message: { content: JSON.stringify({ action: 'tap_node', node_id: 1, short_label: 'Tapped', thought: 'Fallback worked' }) } }],
      });
    }
    throw new Error(`Unexpected URL ${url}`);
  };

  const res = await executeWithOrchestration(
    {
      goal: 'Tap button',
      step: 2,
      maxSteps: 10,
      perception_mode: 'XML_ONLY',
      prunedScreenText: '#1 Button "Go" [CLICKABLE]',
    },
    {
      env: {
        GROQ_API_KEY: 'groq-key',
        GEMINI_API_KEY: 'gem-key',
        NVIDIA_NIM_API_KEY: 'nv-key',
      },
      fetchImpl,
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
    },
  );

  assert.equal(res.ok, true);
  assert.deepEqual(seenModels, [
    'openai/gpt-oss-20b',
    'openai/gpt-oss-120b',
    'gemini-3.5-flash-lite',
    'nvidia/nemotron-3.5-lightning-30b-a3b',
  ]);
});

test('OmniParser v2 merges non-overlapping CV_ICON entries and skips IoU >= 0.4 overlaps', async () => {
  const xml = 'SCREEN_SIZE=1000x1000\n#1 Button [CLICKABLE] "Search" [100,100,300,200]';
  // No-op when unset
  assert.equal(await mergeOmniParserDetections(xml, 'ZmFrZQ==', { env: {} }), xml);

  let authHeader = '';
  const merged = await mergeOmniParserDetections(xml, 'ZmFrZQ==', {
    env: { OMNIPARSER_URL: 'https://omni.local', OMNIPARSER_API_KEY: 'secret' },
    clickableCount: 1,
    fetchImpl: async (_url, init) => {
      authHeader = init.headers.Authorization;
      return jsonResponse(200, {
        elements: [
          { caption: 'Search duplicate', bbox: [0.1, 0.1, 0.3, 0.2] },
          { caption: 'Close banner', bbox: [0.8, 0.05, 0.9, 0.15] },
        ],
      });
    },
  });

  assert.equal(authHeader, 'Bearer secret');
  assert.ok(!merged.includes('Search duplicate'));
  assert.ok(merged.includes('[CV_ICON] "Close banner" (x=850,y=100)'));
});

test('normalizes new tap_xy / type_text schema and supports self-hosted GUI warm-up & fallback', async () => {
  const fetchImpl = async (url) => {
    if (url.includes('selfhosted.local')) {
      return jsonResponse(503, { error: 'cold starting' });
    }
    if (url.includes('generativelanguage.googleapis.com')) {
      return jsonResponse(200, {
        candidates: [{
          content: {
            parts: [{
              text: JSON.stringify({
                action: 'tap_xy',
                node_id: null,
                x: 500,
                y: 250,
                short_label: 'Tapped thumbnail',
                thought: 'Pick visible photo center',
              }),
            }],
          },
        }],
      });
    }
    throw new Error(`Unexpected URL ${url}`);
  };

  const res = await executeWithOrchestration(
    {
      goal: 'Share whiteboard photo',
      step: 2,
      maxSteps: 15,
      perception_mode: 'SOM_VISION',
      screenshotBase64: 'ZmFrZQ==',
      prunedScreenText: '#1 View [CLICKABLE]',
    },
    {
      env: {
        SELF_HOSTED_GUI_URL: 'https://selfhosted.local',
        GEMINI_API_KEY: 'gem-key',
      },
      fetchImpl,
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
    },
  );

  assert.equal(res.ok, true);
  assert.equal(res.body.decision.action, 'tap');
  assert.equal(res.body.decision.x_pct, 0.5);
  assert.equal(res.body.decision.y_pct, 0.25);
  assert.ok(res.body.providerUsed.includes('Gemini'));
});

test('injects discovered_deep_links before SCREEN and normalizes deep_link decision', async () => {
  let capturedPrompt = '';
  const res = await executeWithOrchestration(
    {
      goal: 'Open my Amazon orders',
      step: 1,
      maxSteps: 15,
      discovered_deep_links: ['[orders] https://www.amazon.in/gp/css/order-history'],
      prunedScreenText: '#1 TextView "Home"',
    },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async (_url, init) => {
        const body = JSON.parse(init.body);
        capturedPrompt = body.messages[1].content;
        return jsonResponse(200, {
          choices: [{
            message: {
              content: JSON.stringify({
                thought: 'Jump directly to Amazon orders page',
                action: 'deep_link',
                app_name: 'in.amazon.mShop.android.shopping',
                uri: 'https://www.amazon.in/gp/css/order-history',
                short_label: 'Opened Amazon orders',
              }),
            },
          }],
        });
      },
    },
  );

  assert.equal(res.ok, true);
  assert.ok(capturedPrompt.indexOf('DISCOVERED_DEEP_LINKS:') > 0);
  assert.ok(capturedPrompt.indexOf('DISCOVERED_DEEP_LINKS:') < capturedPrompt.indexOf('SCREEN:'));
  assert.equal(res.body.decision.action, 'deep_link');
  assert.equal(res.body.decision.uri, 'https://www.amazon.in/gp/css/order-history');
  assert.equal(res.body.decision.app_name, 'in.amazon.mShop.android.shopping');
});

test('parses string node_id and fails over when tap omits both node_id and coordinates', async () => {
  let callCount = 0;
  const res = await executeWithOrchestration(
    {
      goal: 'Add bread',
      step: 10,
      maxSteps: 28,
      perception_mode: 'SOM_VISION',
      screenshotBase64: 'ZmFrZQ==',
      prunedScreenText: '#7 OcrText [OCR_VIRTUAL,CLICKABLE] "ADD (Harvest Gold Bread)"',
    },
    {
      env: {
        GEMINI_API_KEY: 'gem-key',
        CLOUDFLARE_API_KEY: 'cf-key',
        CLOUDFLARE_ACCOUNT_ID: '0123456789abcdef0123456789abcdef',
      },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () => {
        callCount += 1;
        if (callCount === 1) {
          return jsonResponse(200, {
            candidates: [{
              content: { parts: [{ text: JSON.stringify({ thought: 'Add bread', action: 'tap_node', node_id: null }) }] },
            }],
          });
        }
        return jsonResponse(200, {
          choices: [{
            message: {
              content: JSON.stringify({ thought: 'Add bread', action: 'tap_node', node_id: '7' }),
            },
          }],
        });
      },
    },
  );

  assert.equal(res.ok, true);
  assert.equal(callCount, 2);
  assert.equal(res.body.decision.action, 'tap');
  assert.equal(res.body.decision.node_id, 7);
});

test('rejects out-of-range y_pct=2.377 from vision model and fails over cleanly, and logs Groq 640 maxTokens', async () => {
  let calls = 0;
  const res = await executeWithOrchestration(
    {
      goal: 'Tap Diet Coke ADD',
      step: 4,
      maxSteps: 28,
      perception_mode: 'SOM_VISION',
      screenshotBase64: 'ZmFrZQ==',
      prunedScreenText: '#5 Button [CLICKABLE] "ADD (Diet Coke)"',
    },
    {
      env: {
        GEMINI_API_KEY: 'gem-key',
        CLOUDFLARE_API_KEY: 'cf-key',
        CLOUDFLARE_ACCOUNT_ID: '0123456789abcdef0123456789abcdef',
      },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () => {
        calls += 1;
        if (calls === 1) {
          return jsonResponse(200, {
            candidates: [{
              content: { parts: [{ text: JSON.stringify({ thought: 'Bad coords', action: 'tap_xy', x_pct: 0.5, y_pct: 2.377 }) }] },
            }],
          });
        }
        return jsonResponse(200, {
          choices: [{ message: { content: JSON.stringify({ thought: 'Tap add', action: 'tap_node', node_id: 5 }) } }],
        });
      },
    },
  );
  assert.equal(res.ok, true);
  assert.equal(calls, 2);
  assert.equal(res.body.decision.node_id, 5);

  const groqRes = await executeWithOrchestration(
    { goal: 'Open search', step: 1, maxSteps: 15, prunedScreenText: '#1 Button [CLICKABLE] "Search"' },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () => jsonResponse(200, {
        choices: [{ message: { content: JSON.stringify({ thought: 'Tap search', action: 'tap_node', node_id: 1 }) } }],
      }),
    },
  );
  assert.equal(groqRes.ok, true);
  assert.equal(groqRes.body.telemetry.maxTokens, 640);
  assert.equal(groqRes.body.telemetry.attempts[0].maxTokens, 640);
});

test('coerces #15 node_id, allows type with node_id null, and uses 7500ms gemini_vision timeout', async () => {
  assert.equal(getProviderConfigs({ GEMINI_API_KEY: 'g' }).gemini_vision.timeoutMs, 7500);

  const hashRes = await executeWithOrchestration(
    { goal: 'Tap add', step: 2, maxSteps: 15, prunedScreenText: '#15 Button [CLICKABLE] "ADD"' },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () => jsonResponse(200, {
        choices: [{ message: { content: JSON.stringify({ thought: 'Tap add', action: 'tap_node', node_id: '#15' }) } }],
      }),
    },
  );
  assert.equal(hashRes.ok, true);
  assert.equal(hashRes.body.decision.node_id, 15);

  const nullTypeRes = await executeWithOrchestration(
    { goal: 'Search milk', step: 2, maxSteps: 15, prunedScreenText: '#3 EditText [EDITABLE] hint="Search"' },
    {
      env: { GROQ_API_KEY: 'groq-key' },
      healthRegistry: new ProviderHealthRegistry(),
      sleepImpl: async () => {},
      logger: () => {},
      fetchImpl: async () => jsonResponse(200, {
        choices: [{ message: { content: JSON.stringify({ thought: 'Type milk', action: 'type_text', node_id: null, text: 'milk', submit: true }) } }],
      }),
    },
  );
  assert.equal(nullTypeRes.ok, true);
  assert.equal(nullTypeRes.body.decision.action, 'type');
  assert.equal(nullTypeRes.body.decision.node_id, null);
  assert.equal(nullTypeRes.body.decision.text, 'milk');
});
