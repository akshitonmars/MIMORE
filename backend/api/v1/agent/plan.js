import { verifyClientAuth } from '../_lib/auth.js';
import { planIntentAndTier, warmSelfHostedGuiEndpoint } from '../_lib/providerRouter.js';
import { handleIntentRoute, handleWebAnswer, handleWebStep } from '../_lib/webEngine.js';

export default async function handler(req, res) {
  const route = String(req.query?._route || '').trim();
  if (route === 'web-answer' || String(req.url || '').startsWith('/web/answer') || String(req.url || '').startsWith('/v1/web/answer')) {
    return handleWebAnswer(req, res);
  }
  if (route === 'web-step' || String(req.url || '').startsWith('/web/step') || String(req.url || '').startsWith('/v1/web/step')) {
    return handleWebStep(req, res);
  }
  if (route === 'intent-route' || String(req.url || '').startsWith('/v1/agent/route')) {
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
