import { verifyClientAuth } from '../_lib/auth.js';
import {
  handleContextCalibrate,
  handleContextConfirmSent,
  handleContextSandboxTurn,
  handleContextStatus,
  handleContextWhatsAppTurn,
} from '../_lib/contextEngine.js';
import {
  handleDeskAct,
  handleDeskChat,
  handleDeskChatStream,
  handleDeskEvaluateWatch,
  handleDeskSessionControl,
} from '../_lib/deskEngine.js';
import { planIntentAndTier, warmSelfHostedGuiEndpoint } from '../_lib/providerRouter.js';
import { buildUpdateManifest, fetchLatestAppVersion } from '../_lib/updateManifest.js';
import { handleIntentRoute, handleWebAnswer, handleWebStep } from '../_lib/webEngine.js';

export default async function handler(req, res) {
  const route = String(req.query?._route || '').trim();
  const url = String(req.url || '');
  if (route === 'app-version' || url.startsWith('/app/version') || url.startsWith('/v1/app/version')) {
    res.setHeader('Cache-Control', 'no-store, max-age=0');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    if (req.method !== 'GET') {
      res.setHeader('Allow', 'GET');
      return res.status(405).json({ error: 'Method not allowed' });
    }
    const versionRes = await fetchLatestAppVersion();
    return res.status(versionRes.status).json(versionRes.body);
  }
  if (route === 'app-update' || url.startsWith('/v1/app/update')) {
    res.setHeader('Cache-Control', 'no-store, max-age=0');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    if (req.method !== 'GET') {
      res.setHeader('Allow', 'GET');
      return res.status(405).json({ error: 'Method not allowed' });
    }
    const result = buildUpdateManifest({ query: req.query || {} });
    return res.status(result.status).json(result.body);
  }
  if (route === 'desk-chat-stream' || url.startsWith('/desk/chat/stream') || url.startsWith('/v1/desk/chat/stream')) {
    return handleDeskChatStream(req, res);
  }
  if (route === 'desk-session-control' || url.startsWith('/desk/session/control') || url.startsWith('/v1/desk/session/control')) {
    return handleDeskSessionControl(req, res);
  }
  if (route === 'desk-chat' || url.startsWith('/desk/chat') || url.startsWith('/v1/desk/chat')) {
    return handleDeskChat(req, res);
  }
  if (route === 'desk-act' || url.startsWith('/desk/act') || url.startsWith('/v1/desk/act')) {
    return handleDeskAct(req, res);
  }
  if (route === 'desk-evaluate-watch' || url.startsWith('/desk/evaluate-watch') || url.startsWith('/v1/desk/evaluate-watch')) {
    return handleDeskEvaluateWatch(req, res);
  }
  if (route === 'context-status' || url.startsWith('/context/status') || url.startsWith('/v1/context/status')) {
    return handleContextStatus(req, res);
  }
  if (route === 'context-calibrate' || url.startsWith('/context/calibrate') || url.startsWith('/v1/context/calibrate')) {
    return handleContextCalibrate(req, res);
  }
  if (route === 'context-sandbox-turn' || url.startsWith('/context/sandbox/turn') || url.startsWith('/v1/context/sandbox/turn')) {
    return handleContextSandboxTurn(req, res);
  }
  if (route === 'context-whatsapp-turn' || url.startsWith('/context/whatsapp/turn') || url.startsWith('/v1/context/whatsapp/turn')) {
    return handleContextWhatsAppTurn(req, res);
  }
  if (route === 'context-confirm-sent' || url.startsWith('/context/whatsapp/confirm-sent') || url.startsWith('/v1/context/whatsapp/confirm-sent')) {
    return handleContextConfirmSent(req, res);
  }
  if (route === 'web-answer' || url.startsWith('/web/answer') || url.startsWith('/v1/web/answer')) {
    return handleWebAnswer(req, res);
  }
  if (route === 'web-step' || url.startsWith('/web/step') || url.startsWith('/v1/web/step')) {
    return handleWebStep(req, res);
  }
  if (route === 'intent-route' || url.startsWith('/v1/agent/route')) {
    return handleIntentRoute(req, res);
  }

  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const payload = req.body || {};
  if (!payload.goal) {
    return res.status(400).json({ error: 'Missing required field: goal' });
  }

  // Non-blocking background warm-up ping to hide cold starts on self-hosted GUI endpoints.
  warmSelfHostedGuiEndpoint().catch(() => {});

  const outcome = await planIntentAndTier(payload);
  if (outcome.ok) {
    return res.status(outcome.statusCode).json(outcome.body);
  }
  return res.status(outcome.statusCode).json({
    error: outcome.error,
    attempts: outcome.attempts,
  });
}
