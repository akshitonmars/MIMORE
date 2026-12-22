import { verifyClientAuth } from './_lib/auth.js';
import { executeWithOrchestration } from './_lib/providerRouter.js';
import { limitsForPlan } from './_lib/usagePolicy.js';
import { extractBearerToken, getNeonSql, verifyNeonUser } from './_lib/neon.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const payload = req.body || {};
  if (!payload.goal || !payload.prunedScreenText) {
    return res.status(400).json({ error: 'Missing required fields: goal and prunedScreenText' });
  }

  // Resolve the account's plan for every step so a client cannot raise its own cap.
  const hasBearer = Boolean(extractBearerToken(req));
  const enforceAuth = String(process.env.MIMORE_ENFORCE_AUTH || '').toLowerCase() === 'true';
  let plan = 'free';
  if (hasBearer || enforceAuth) {
    const auth = await verifyNeonUser(req);
    if (!auth.ok) return res.status(auth.status).json({ error: auth.error });
    try {
      const sql = getNeonSql();
      const [profile] = await sql`
        SELECT plan FROM public.profiles WHERE id = ${auth.user.id}::uuid LIMIT 1
      `;
      plan = profile?.plan === 'pro' ? 'pro' : 'free';
    } catch {
      return res.status(503).json({ error: 'Unable to verify your Mimore plan.' });
    }
  }

  const limits = limitsForPlan(plan);
  const requestedStep = Number(payload.step || 0);
  if (Number.isFinite(requestedStep) && requestedStep > limits.maxStepsPerTask) {
    return res.status(403).json({
      error: `${limits.plan === 'pro' ? 'Pro' : 'Free'} plan supports up to ${limits.maxStepsPerTask} AI steps per task.`,
      code: 'step_limit_exceeded',
    });
  }
  const requestedMaxSteps = Number(payload.maxSteps || limits.maxStepsPerTask);
  payload.maxSteps = Math.min(limits.maxStepsPerTask, Math.max(1, requestedMaxSteps));

  const startedAt = Date.now();
  const outcome = await executeWithOrchestration(payload);
  // Privacy-safe metadata telemetry only (no raw screenshots, prompts, or PII).
  console.log(JSON.stringify({
    event: 'mimore_step_telemetry',
    step: requestedStep,
    perception_mode: String(payload.perception_mode || (payload.screenshotBase64 ? 'SOM_VISION' : 'XML_ONLY')),
    provider_used: outcome.body?.providerUsed || null,
    step_ms: Date.now() - startedAt,
    loop_guard_trigger: Boolean(payload.isLoopRecovery),
    ok: outcome.ok,
  }));
  if (outcome.ok) return res.status(outcome.statusCode).json(outcome.body);
  return res.status(outcome.statusCode).json({
    error: outcome.error,
    attempts: outcome.attempts,
  });
}
