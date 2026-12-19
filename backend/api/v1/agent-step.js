import { verifyClientAuth } from './_lib/auth.js';
import { executeWithOrchestration } from './_lib/providerRouter.js';
import { FREE_PLAN_LIMITS } from './_lib/usagePolicy.js';
import { extractBearerToken, verifySupabaseUser } from './_lib/supabase.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const payload = req.body || {};
  if (!payload.goal || !payload.prunedScreenText) {
    return res.status(400).json({ error: 'Missing required fields: goal and prunedScreenText' });
  }

  // Optional strict auth gate when MIMORE_ENFORCE_AUTH=true or when a Bearer JWT is supplied.
  const enforceAuth = String(process.env.MIMORE_ENFORCE_AUTH || '').toLowerCase() === 'true';
  if (enforceAuth || extractBearerToken(req)) {
    const auth = await verifySupabaseUser(req);
    if (!auth.ok && enforceAuth) {
      return res.status(auth.status).json({ error: auth.error });
    }
  }

  // Enforce current Free plan max step ceiling (20) until Pro 30-step execution ships.
  const requestedStep = Number(payload.step || 0);
  if (Number.isFinite(requestedStep) && requestedStep > FREE_PLAN_LIMITS.maxStepsPerTask) {
    return res.status(403).json({
      error: `Free plan supports up to ${FREE_PLAN_LIMITS.maxStepsPerTask} AI steps per task.`,
      code: 'step_limit_exceeded',
    });
  }
  if (Number(payload.maxSteps || 0) > FREE_PLAN_LIMITS.maxStepsPerTask) {
    payload.maxSteps = FREE_PLAN_LIMITS.maxStepsPerTask;
  }

  const outcome = await executeWithOrchestration(payload);
  if (outcome.ok) {
    return res.status(outcome.statusCode).json(outcome.body);
  }
  return res.status(outcome.statusCode).json({
    error: outcome.error,
    attempts: outcome.attempts,
  });
}
