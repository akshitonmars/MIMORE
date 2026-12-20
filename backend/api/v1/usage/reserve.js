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

    if (result.allowed === false) {
      const message = result.reason === 'daily_limit'
        ? `You've used all ${limits.dailyLimit} tasks for today. Your allowance resets at midnight.`
        : `${limits.plan === 'pro' ? 'Pro' : 'Free'} plan allows ${limits.hourlyLimit} tasks per rolling hour.`;
      return res.status(429).json({ ok: false, ...result, message });
    }
    return res.status(200).json({ ok: true, enforcement: 'server_atomic', ...result });
  } catch {
    return res.status(503).json({ ok: false, error: 'Neon task reservation is temporarily unavailable.' });
  }
}
