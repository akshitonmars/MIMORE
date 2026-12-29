import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';
import { limitsForPlan, normalizeTimezone } from '../_lib/usagePolicy.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const body = req.body || {};
  const clientRequestId = String(body.clientRequestId || body.client_request_id || '').trim();
  if (!clientRequestId) return res.status(400).json({ ok: false, error: 'Missing required field: clientRequestId' });

  const timezone = normalizeTimezone(body.timezone);
  const goalPreview = String(body.goal || '').trim().slice(0, 120);

  try {
    const sql = getNeonSql();
    const [profile] = await sql`
      SELECT plan FROM public.profiles WHERE id = ${auth.user.id}::uuid LIMIT 1
    `;
    const limits = limitsForPlan(profile?.plan);
    const maxSteps = Math.min(
      limits.maxStepsPerTask,
      Math.max(1, Number(body.maxSteps || limits.maxStepsPerTask)),
    );

    const [row] = await sql`
      SELECT public.reserve_task_slot(
        ${auth.user.id}::uuid,
        ${clientRequestId},
        ${timezone},
        ${goalPreview},
        ${limits.hourlyLimit},
        ${limits.dailyLimit},
        ${maxSteps}
      ) AS result
    `;
    const result = row?.result;
    if (!result || typeof result.allowed !== 'boolean') {
      return res.status(500).json({ ok: false, error: 'Neon returned an invalid reservation result.' });
    }

    const dailyUsed = Math.min(limits.dailyLimit, Number(result.daily_used ?? result.used ?? 0));
    const dailyLimit = Number(result.daily_limit ?? result.limit ?? limits.dailyLimit);
    const hourlyUsed = Math.min(limits.hourlyLimit, Number(result.hourly_used ?? 0));
    const hourlyLimit = Number(result.hourly_limit ?? limits.hourlyLimit);
    const toIsoUtc = (raw) => {
      if (!raw) return null;
      const ms = typeof raw === 'number' ? raw : Date.parse(String(raw));
      return Number.isFinite(ms) ? new Date(ms).toISOString() : null;
    };
    const resetsAt = toIsoUtc(result.daily_reset_at || result.resets_at || result.reset_at);
    const nextUnlockAt = toIsoUtc(result.next_unlock_at || result.next_eligible_at);
    const usage = {
      uid: auth.user.firebaseUid || auth.user.id,
      serverUserId: auth.user.id,
      used: dailyUsed,
      limit: dailyLimit,
      remaining: Math.max(0, dailyLimit - dailyUsed),
      hourlyUsed,
      hourlyLimit,
      hourlyRemaining: Math.max(0, hourlyLimit - hourlyUsed),
      maxStepsPerTask: limits.maxStepsPerTask,
      tier: limits.plan,
      resets_at: resetsAt,
      daily_reset_at: resetsAt,
      next_eligible_at: nextUnlockAt,
      next_unlock_at: nextUnlockAt,
      limit_reason: result.allowed ? null : (result.reason || 'daily_limit'),
    };

    if (result.allowed === false) {
      const message = result.reason === 'daily_limit'
        ? `You've used all ${limits.dailyLimit} tasks for today. Your allowance resets at midnight.`
        : `${limits.plan === 'pro' ? 'Pro' : 'Free'} plan allows ${limits.hourlyLimit} tasks per rolling hour.`;
      return res.status(429).json({
        ok: false,
        code: 'QUOTA_EXCEEDED',
        ...result,
        resets_at: resetsAt,
        daily_reset_at: resetsAt,
        next_eligible_at: nextUnlockAt,
        next_unlock_at: nextUnlockAt,
        usage,
        message,
      });
    }
    return res.status(200).json({
      ok: true,
      enforcement: 'server_atomic',
      ...result,
      resets_at: resetsAt,
      daily_reset_at: resetsAt,
      next_eligible_at: nextUnlockAt,
      next_unlock_at: nextUnlockAt,
      usage,
    });
  } catch {
    return res.status(503).json({ ok: false, error: 'Neon task reservation is temporarily unavailable.' });
  }
}
