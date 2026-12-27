import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';
import {
  FREE_PLAN_LIMITS,
  buildDailyHistory,
  evaluateUsageSnapshot,
  limitsForPlan,
  normalizeTimezone,
  toFlatUsageSummary,
} from '../_lib/usagePolicy.js';

export default async function handler(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  // Always derive user identity strictly from verified Bearer token (ignore any client user_id).
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  try {
    const sql = getNeonSql();
    const tz = normalizeTimezone(req.query?.timezone || req.headers['x-mimore-timezone']);
    const since = new Date(Date.now() - 32 * 24 * 60 * 60 * 1000).toISOString();
    const events = await sql`
      SELECT id, client_request_id, goal_preview, to_char(local_date, 'YYYY-MM-DD') AS local_date, timezone, status,
             steps_used, max_steps, started_at, finished_at
      FROM public.task_usage_events
      WHERE user_id = ${auth.user.id}::uuid
        AND started_at >= ${since}::timestamptz
      ORDER BY started_at DESC
      LIMIT 500
    `;

    const [profile] = await sql`
      SELECT plan FROM public.profiles WHERE id = ${auth.user.id}::uuid LIMIT 1
    `;
    const limits = limitsForPlan(profile?.plan);
    const snapshot = evaluateUsageSnapshot({
      events,
      nowMs: Date.now(),
      timeZone: tz,
      limits,
    });
    const usage = toFlatUsageSummary({
      uid: auth.user.firebaseUid || auth.user.id,
      serverUserId: auth.user.id,
      snapshot,
    });
    const dailyHistory = buildDailyHistory(events, tz);

    return res.status(200).json({
      ok: true,
      configured: true,
      enforcement: 'server',
      ...usage,
      usage,
      snapshot,
      planLimits: { free: FREE_PLAN_LIMITS, pro: limitsForPlan('pro') },
      dailyHistory,
      recentEvents: events.slice(0, 20).map((ev) => ({
        id: ev.id,
        clientRequestId: ev.client_request_id,
        goalPreview: ev.goal_preview || '',
        status: ev.status,
        stepsUsed: Number(ev.steps_used || 0),
        maxSteps: Number(ev.max_steps || FREE_PLAN_LIMITS.maxStepsPerTask),
        startedAt: ev.started_at,
        finishedAt: ev.finished_at,
      })),
    });
  } catch (error) {
    console.error('usage index failed:', error?.message || error);
    return res.status(503).json({ ok: false, configured: false, error: 'Neon usage service is unavailable.' });
  }
}
