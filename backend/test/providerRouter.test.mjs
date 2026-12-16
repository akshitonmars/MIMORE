import test from 'node:test';
import assert from 'node:assert/strict';
import {
  ProviderHealthRegistry,
  computeTaskMaxTokens,
  executeWithOrchestration,
} from '../api/v1/_lib/providerRouter.js';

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

test('bounds max_tokens per task instead of defaulting to 65536', () => {
  assert.equal(computeTaskMaxTokens({ step: 2, requiresPlanning: false }, 1024, {}), 700);
  assert.equal(computeTaskMaxTokens({ step: 1, requiresPlanning: true }, 1536, {}), 1200);
  assert.equal(computeTaskMaxTokens({ step: 1, requiresPlanning: true }, 600, {}), 600);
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
