import { verifyClientAuth } from '../_lib/auth.js';
import { getSupabaseConfig, supabaseRestRequest, verifySupabaseUser } from '../_lib/supabase.js';
import {
  FREE_PLAN_LIMITS,
  PRO_PLANNED_LIMITS,
  evaluateUsageSnapshot,
  normalizeTimezone,
} from '../_lib/usagePolicy.js';

export default async function handler(req, res) {
  if (req.method !== 'GET') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const cfg = getSupabaseConfig();
  if (!cfg.configured) {
    return res.status(200).json({
      ok: true,
      configured: false,
      enforcement: 'local_only',
      limits: FREE_PLAN_LIMITS,
      plannedProLimits: PRO_PLANNED_LIMITS,
      message: 'Backend usage sync is awaiting Supabase configuration.',
    });
  }

  const auth = await verifySupabaseUser(req);
  if (!auth.ok) {
    return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });
  }

  const tz = normalizeTimezone(req.query?.timezone || req.headers['x-mimore-timezone']);
  const thirtyDaysAgoIso = new Date(Date.now() - 32 * 24 * 60 * 60 * 1000).toISOString();

  const eventsRes = await supabaseRestRequest(
    `/rest/v1/task_usage_events?user_id=eq.${encodeURIComponent(auth.user.id)}&started_at=gte.${encodeURIComponent(thirtyDaysAgoIso)}&order=started_at.desc&limit=500`,
    { userToken: auth.token },
  );

  if (!eventsRes.ok) {
    return res.status(eventsRes.status).json({ ok: false, error: eventsRes.error });
  }

  const events = Array.isArray(eventsRes.data) ? eventsRes.data : [];
  const snapshot = evaluateUsageSnapshot({
    events,
    nowMs: Date.now(),
    timeZone: tz,
    limits: FREE_PLAN_LIMITS,
  });

  // Aggregate daily history only from real stored rows.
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
    plannedProLimits: PRO_PLANNED_LIMITS,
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
}
