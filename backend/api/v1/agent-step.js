const SYSTEM_PROMPT = `You are Mimore, an intelligent, calm native Android OS assistant.
You receive:
- The user's true GOAL (interpret intent, not just literal clicks)
- DEVICE_CONTEXT (installed apps, active app/window, keyboard status, network, battery, and whether Library saving is permitted)
- STEP_HISTORY (previous actions and outcomes)
- BLOCKED_ACTIONS (actions that already failed or stalled on this screen — NEVER repeat them)
- SCREEN (pruned accessibility UI tree; sensitive PII is redacted locally)

Output ONLY valid JSON matching this schema:
{
  "thought": "Brief 1-sentence intent-aware reasoning",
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
6. Only include "captured_items" when DEVICE_CONTEXT shows library_capture_allowed=true AND you observed useful structured data worth saving.
7. If you cannot locate a control in the UI tree on a WebView/custom canvas and a screenshot is attached, you may specify normalized coordinates "x_pct" (0.0-1.0) and "y_pct" (0.0-1.0) with action "tap".
8. When the user's goal is satisfied, immediately return action "done" with clear "thought" and "summary_cards".`;

function buildUserPrompt(payload) {
  const lines = [];
  lines.push(`GOAL: ${payload.goal}`);
  lines.push(`STEP: ${payload.step}/${payload.maxSteps}`);
  if (payload.deviceContext) {
    const dc = { ...payload.deviceContext };
    if (Array.isArray(dc.installed_apps)) {
      dc.installed_apps = dc.installed_apps.slice(0, 25).map((a) => `${a.name}:${a.packageName}`);
    }
    lines.push(`DEVICE_CONTEXT: ${JSON.stringify(dc)}`);
  }
  if (Array.isArray(payload.stepHistory) && payload.stepHistory.length > 0) {
    lines.push(`STEP_HISTORY:\n${payload.stepHistory.join('\n')}`);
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

function extractDecisionJson(rawText, providerName) {
  const trimmed = String(rawText || '')
    .trim()
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();

  const start = trimmed.indexOf('{');
  const end = trimmed.lastIndexOf('}');
  if (start < 0 || end <= start) {
    throw new Error(`${providerName}: No JSON object in response`);
  }
  const parsed = JSON.parse(trimmed.slice(start, end + 1));
  if (!parsed || typeof parsed.action !== 'string') {
    throw new Error(`${providerName}: Missing action field`);
  }
  return {
    thought: String(parsed.thought || ''),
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

async function callGemini(prompt, screenshotBase64) {
  const apiKey = (process.env.GEMINI_API_KEY || '').trim();
  if (!apiKey) throw { code: 401, retryable: true, message: 'Gemini not configured' };

  const model = (process.env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim();
  const parts = [{ text: prompt }];
  if (screenshotBase64) {
    parts.push({
      inline_data: {
        mime_type: 'image/jpeg',
        data: screenshotBase64,
      },
    });
  }

  const response = await fetch(
    `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(apiKey)}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      signal: AbortSignal.timeout(18000),
      body: JSON.stringify({
        system_instruction: { parts: [{ text: SYSTEM_PROMPT }] },
        contents: [{ role: 'user', parts }],
        generationConfig: {
          temperature: 0.1,
          responseMimeType: 'application/json',
        },
      }),
    },
  );

  if (!response.ok) {
    const errText = await response.text();
    throw {
      code: response.status,
      retryable: response.status === 429 || response.status >= 500 || response.status === 408,
      message: `Gemini HTTP ${response.status}: ${errText.slice(0, 180)}`,
    };
  }

  const data = await response.json();
  const text = data?.candidates?.[0]?.content?.parts?.find((p) => p?.text)?.text;
  if (!text) throw { code: 502, retryable: true, message: 'Gemini returned empty candidate' };
  return {
    providerUsed: `Gemini (${model})`,
    escalatedToVision: Boolean(screenshotBase64),
    decision: extractDecisionJson(text, 'Gemini'),
  };
}

async function callOpenAiCompatible({ label, url, apiKey, model, prompt, screenshotBase64, supportsVision, extraHeaders = {} }) {
  if (!apiKey) throw { code: 401, retryable: true, message: `${label} not configured` };

  const userContent = screenshotBase64 && supportsVision
    ? [
        { type: 'text', text: prompt },
        { type: 'image_url', image_url: { url: `data:image/jpeg;base64,${screenshotBase64}` } },
      ]
    : prompt;

  const response = await fetch(url, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${apiKey}`,
      ...extraHeaders,
    },
    signal: AbortSignal.timeout(16000),
    body: JSON.stringify({
      model,
      temperature: 0.1,
      response_format: { type: 'json_object' },
      messages: [
        { role: 'system', content: SYSTEM_PROMPT },
        { role: 'user', content: userContent },
      ],
    }),
  });

  if (!response.ok) {
    const errText = await response.text();
    throw {
      code: response.status,
      retryable: response.status === 429 || response.status >= 500 || response.status === 408 || response.status === 404,
      message: `${label} HTTP ${response.status}: ${errText.slice(0, 180)}`,
    };
  }

  const data = await response.json();
  const text = data?.choices?.[0]?.message?.content;
  if (!text) throw { code: 502, retryable: true, message: `${label} returned empty content` };
  return {
    providerUsed: `${label} (${model})`,
    escalatedToVision: Boolean(screenshotBase64 && supportsVision),
    decision: extractDecisionJson(text, label),
  };
}

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }

  const expectedToken = (process.env.MIMORE_CLIENT_TOKEN || '').trim();
  if (expectedToken) {
    const provided = String(req.headers['x-mimore-client-token'] || '').trim();
    if (provided !== expectedToken) {
      return res.status(401).json({ error: 'Invalid client token' });
    }
  }

  const payload = req.body || {};
  if (!payload.goal || !payload.prunedScreenText) {
    return res.status(400).json({ error: 'Missing required fields: goal and prunedScreenText' });
  }

  const prompt = buildUserPrompt(payload);
  const screenshot = typeof payload.screenshotBase64 === 'string' && payload.screenshotBase64.length > 0
    ? payload.screenshotBase64
    : null;
  const needsMultimodal = Boolean(screenshot) || Boolean(payload.requiresPlanning) || Boolean(payload.isLoopRecovery) || Number(payload.step) <= 1;

  const groqRunner = () => callOpenAiCompatible({
    label: 'Groq',
    url: 'https://api.groq.com/openai/v1/chat/completions',
    apiKey: (process.env.GROQ_API_KEY || '').trim(),
    model: (process.env.GROQ_MODEL || 'openai/gpt-oss-20b').trim(),
    prompt,
    screenshotBase64: null,
    supportsVision: false,
  });

  const nvidiaRunner = () => callOpenAiCompatible({
    label: 'NVIDIA NIM',
    url: 'https://integrate.api.nvidia.com/v1/chat/completions',
    apiKey: (process.env.NVIDIA_NIM_API_KEY || '').trim(),
    model: (process.env.NVIDIA_NIM_MODEL || 'nvidia/nemotron-3.5-lightning-30b-a3b').trim(),
    prompt,
    screenshotBase64: null,
    supportsVision: false,
  });

  const openRouterRunner = () => callOpenAiCompatible({
    label: 'OpenRouter',
    url: 'https://openrouter.ai/api/v1/chat/completions',
    apiKey: (process.env.OPENROUTER_API_KEY || '').trim(),
    model: (process.env.OPENROUTER_MODEL || 'google/gemini-3.8-flash').trim(),
    prompt,
    screenshotBase64: screenshot,
    supportsVision: true,
    extraHeaders: { 'X-Title': 'Mimore Android OS Agent' },
  });

  const geminiRunner = () => callGemini(prompt, screenshot);

  const candidates = [];
  if (needsMultimodal) {
    if ((process.env.GEMINI_API_KEY || '').trim()) candidates.push({ name: 'Gemini', run: geminiRunner });
    if ((process.env.OPENROUTER_API_KEY || '').trim()) candidates.push({ name: 'OpenRouter', run: openRouterRunner });
    if ((process.env.GROQ_API_KEY || '').trim()) candidates.push({ name: 'Groq', run: groqRunner });
    if ((process.env.NVIDIA_NIM_API_KEY || '').trim()) candidates.push({ name: 'NVIDIA NIM', run: nvidiaRunner });
  } else {
    if ((process.env.GROQ_API_KEY || '').trim()) candidates.push({ name: 'Groq', run: groqRunner });
    if ((process.env.NVIDIA_NIM_API_KEY || '').trim()) candidates.push({ name: 'NVIDIA NIM', run: nvidiaRunner });
    if ((process.env.OPENROUTER_API_KEY || '').trim()) candidates.push({ name: 'OpenRouter', run: openRouterRunner });
    if ((process.env.GEMINI_API_KEY || '').trim()) candidates.push({ name: 'Gemini', run: geminiRunner });
  }

  if (candidates.length === 0) {
    return res.status(503).json({
      error: 'No AI provider keys configured on backend server environment.',
    });
  }

  const failures = [];
  for (let i = 0; i < candidates.length; i++) {
    const candidate = candidates[i];
    try {
      const result = await candidate.run();
      return res.status(200).json({
        ...result,
        failoverReason: i > 0 ? failures.join(' -> ') : null,
      });
    } catch (err) {
      const msg = err?.message || String(err);
      failures.push(`${candidate.name}: ${msg}`);
    }
  }

  return res.status(502).json({
    error: `All backend providers failed: ${failures.join(' | ')}`,
  });
}
