import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';
import {
  evaluateUsageSnapshot,
  limitsForPlan,
  normalizeTimezone,
  toFlatUsageSummary,
} from '../_lib/usagePolicy.js';

const ALLOWED_STATUSES = new Set(['running', 'completed', 'failed', 'cancelled']);

export default async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const body = req.body || {};
  const clientRequestId = String(body.clientRequestId || body.client_request_id || '').trim();
  if (!clientRequestId) return res.status(400).json({ ok: false, error: 'Missing required field: clientRequestId' });

  const rawStatus = String(body.status || 'completed').trim().toLowerCase();
  const status = ALLOWED_STATUSES.has(rawStatus) ? rawStatus : 'completed';
  const stepsUsed = Math.max(0, Math.min(30, Number(body.stepsUsed ?? body.steps_used ?? 0)));
  const tz = normalizeTimezone(body.timezone || req.headers['x-mimore-timezone']);

  try {
    const sql = getNeonSql();
    const [updated] = await sql`
      UPDATE public.task_usage_events
      SET status = ${status},
          steps_used = CASE WHEN ${stepsUsed} > 0 THEN ${stepsUsed} ELSE steps_used END,
          finished_at = CASE WHEN ${status} = 'running' THEN NULL ELSE now() END
      WHERE client_request_id = ${clientRequestId}
        AND user_id = ${auth.user.id}::uuid
      RETURNING *
    `;
    if (!updated) return res.status(404).json({ ok: false, error: 'Task usage event not found.' });

    const since = new Date(Date.now() - 32 * 24 * 60 * 60 * 1000).toISOString();
    const [events, profileRows] = await Promise.all([
      sql`
        SELECT id, client_request_id, goal_preview, to_char(local_date, 'YYYY-MM-DD') AS local_date, timezone, status,
               steps_used, max_steps, started_at, finished_at
        FROM public.task_usage_events
        WHERE user_id = ${auth.user.id}::uuid
          AND started_at >= ${since}::timestamptz
        ORDER BY started_at DESC
        LIMIT 500
      `,
      sql`SELECT plan FROM public.profiles WHERE id = ${auth.user.id}::uuid LIMIT 1`,
    ]);
    const limits = limitsForPlan(profileRows?.[0]?.plan);
    const snapshot = evaluateUsageSnapshot({ events, nowMs: Date.now(), timeZone: tz, limits });
    const usage = toFlatUsageSummary({
      uid: auth.user.firebaseUid || auth.user.id,
      serverUserId: auth.user.id,
      snapshot,
    });

    return res.status(200).json({ ok: true, updated, usage, snapshot });
  } catch (error) {
    console.error('usage complete failed:', error?.message || error);
    return res.status(503).json({ ok: false, error: 'Neon task completion sync is unavailable.' });
  }
}
