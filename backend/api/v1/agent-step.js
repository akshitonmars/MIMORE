import { verifyClientAuth } from './_lib/auth.js';
import { executeWithOrchestration } from './_lib/providerRouter.js';
import {
  evaluateUsageSnapshot,
  limitsForPlan,
  normalizeTimezone,
  toFlatUsageSummary,
} from './_lib/usagePolicy.js';
import { extractBearerToken, getNeonSql, verifyNeonUser } from './_lib/neon.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const payload = req.body || {};
  if (!payload.goal || !payload.prunedScreenText) {
    return res.status(400).json({ error: 'Missing required fields: goal and prunedScreenText' });
  }

  // Resolve the account's plan and authoritative usage strictly from verified token.
  const hasBearer = Boolean(extractBearerToken(req));
  const enforceAuth = String(process.env.MIMORE_ENFORCE_AUTH || '').toLowerCase() === 'true';
  const tz = normalizeTimezone(req.headers['x-mimore-timezone'] || payload.timezone);
  let plan = 'free';
  let usageSummary = null;
  let usageSnapshot = null;
  const requestedStep = Number(payload.step || 0);

  if (hasBearer || enforceAuth) {
    const auth = await verifyNeonUser(req);
    if (!auth.ok) return res.status(auth.status).json({ error: auth.error });
    try {
      const sql = getNeonSql();
      const since = new Date(Date.now() - 32 * 24 * 60 * 60 * 1000).toISOString();
      const [profileRows, events] = await Promise.all([
        sql`SELECT plan FROM public.profiles WHERE id = ${auth.user.id}::uuid LIMIT 1`,
        sql`
          SELECT id, client_request_id, to_char(local_date, 'YYYY-MM-DD') AS local_date, timezone, status, steps_used, max_steps, started_at, finished_at
          FROM public.task_usage_events
          WHERE user_id = ${auth.user.id}::uuid
            AND started_at >= ${since}::timestamptz
          ORDER BY started_at DESC
          LIMIT 500
        `,
      ]);
      plan = profileRows?.[0]?.plan === 'pro' ? 'pro' : 'free';
      const limits = limitsForPlan(plan);
      usageSnapshot = evaluateUsageSnapshot({ events, nowMs: Date.now(), timeZone: tz, limits });
      usageSummary = toFlatUsageSummary({
        uid: auth.user.firebaseUid || auth.user.id,
        serverUserId: auth.user.id,
        snapshot: usageSnapshot,
      });

      // Enforce daily quota server-side even if a client skips /v1/usage/reserve.
      // Allow active reserved runs (status === 'running') to complete their remaining steps.
      const hasRunningTask = events.some((ev) => ev.status === 'running');
      if (usageSnapshot.dailyUsed > limits.dailyLimit || (usageSnapshot.dailyUsed >= limits.dailyLimit && !hasRunningTask)) {
        return res.status(429).json({
          ok: false,
          code: 'QUOTA_EXCEEDED',
          error: `You've used all ${limits.dailyLimit} tasks for today. Your allowance resets at midnight.`,
          resets_at: usageSnapshot.dailyResetAt,
          usage: usageSummary,
        });
      }
    } catch (error) {
      console.error('agent-step plan/usage verification failed:', error?.message || error);
      return res.status(503).json({ error: 'Unable to verify your Mimore plan and usage.' });
    }
  }

  const limits = limitsForPlan(plan);
  if (Number.isFinite(requestedStep) && requestedStep > limits.maxStepsPerTask) {
    return res.status(403).json({
      error: `${limits.plan === 'pro' ? 'Pro' : 'Free'} plan supports up to ${limits.maxStepsPerTask} AI steps per task.`,
      code: 'step_limit_exceeded',
      ...(usageSummary ? { usage: usageSummary } : {}),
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
  if (outcome.ok) {
    return res.status(outcome.statusCode).json({
      ...outcome.body,
      ...(usageSummary ? { usage: usageSummary, usageSnapshot } : {}),
    });
  }
  return res.status(outcome.statusCode).json({
    error: outcome.error,
    attempts: outcome.attempts,
    ...(usageSummary ? { usage: usageSummary } : {}),
  });
}
