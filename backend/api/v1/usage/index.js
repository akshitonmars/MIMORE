import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';
import {
  FREE_PLAN_LIMITS,
  limitsForPlan,
  evaluateUsageSnapshot,
  normalizeTimezone,
} from '../_lib/usagePolicy.js';

export default async function handler(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  try {
    const sql = getNeonSql();
    const tz = normalizeTimezone(req.query?.timezone || req.headers['x-mimore-timezone']);
    const since = new Date(Date.now() - 32 * 24 * 60 * 60 * 1000).toISOString();
    const events = await sql`
      SELECT id, client_request_id, goal_preview, local_date, timezone, status,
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

    const dailyMap = new Map();
    for (const ev of events) {
      const key = ev.local_date || String(ev.started_at || '').slice(0, 10);
      if (!key) continue;
      const prev = dailyMap.get(key) || { date: key, tasks: 0, completed: 0, failed: 0, steps: 0 };
      prev.tasks += 1;
      if (ev.status === 'completed') prev.completed += 1;
      if (ev.status === 'failed' || ev.status === 'cancelled') prev.failed += 1;
      prev.steps += Number(ev.steps_used || 0);
      dailyMap.set(key, prev);
    }

    return res.status(200).json({
      ok: true,
      configured: true,
      enforcement: 'server',
      snapshot,
      planLimits: { free: FREE_PLAN_LIMITS, pro: limitsForPlan('pro') },
      dailyHistory: Array.from(dailyMap.values()).sort((a, b) => b.date.localeCompare(a.date)).slice(0, 14),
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
  } catch {
    return res.status(503).json({ ok: false, configured: false, error: 'Neon usage service is unavailable.' });
  }
}
