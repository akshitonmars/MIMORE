import { verifyClientAuth } from '../_lib/auth.js';
import { getSupabaseConfig, supabaseRestRequest, verifySupabaseUser } from '../_lib/supabase.js';
import {
  FREE_PLAN_LIMITS,
  checkReservationAllowed,
  formatLocalDate,
  normalizeTimezone,
} from '../_lib/usagePolicy.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const cfg = getSupabaseConfig();
  if (!cfg.configured) {
    return res.status(503).json({
      ok: false,
      configured: false,
      enforcement: 'local_only',
      error: 'Server usage reservation is awaiting Supabase configuration.',
    });
  }

  const auth = await verifySupabaseUser(req);
  if (!auth.ok) {
    return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });
  }

  const body = req.body || {};
  const clientRequestId = String(body.clientRequestId || body.client_request_id || '').trim();
  if (!clientRequestId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: clientRequestId' });
  }
  const timeZone = normalizeTimezone(body.timezone);
  const goalPreview = String(body.goal || '').trim().slice(0, 120);
  const maxSteps = Math.min(FREE_PLAN_LIMITS.maxStepsPerTask, Math.max(1, Number(body.maxSteps || FREE_PLAN_LIMITS.maxStepsPerTask)));

  // Prefer atomic PostgreSQL RPC when service role key is present.
  if (cfg.adminConfigured) {
    const rpcRes = await supabaseRestRequest('/rest/v1/rpc/reserve_task_slot', {
      method: 'POST',
      useServiceRole: true,
      body: {
        p_user_id: auth.user.id,
        p_client_request_id: clientRequestId,
        p_timezone: timeZone,
        p_goal_preview: goalPreview,
        p_hourly_limit: FREE_PLAN_LIMITS.hourlyLimit,
        p_daily_limit: FREE_PLAN_LIMITS.dailyLimit,
        p_max_steps: maxSteps,
      },
    });
    if (rpcRes.ok && rpcRes.data) {
      const result = rpcRes.data;
      if (result.allowed === false) {
        const message = result.reason === 'daily_limit'
          ? `You've used all ${FREE_PLAN_LIMITS.dailyLimit} tasks for today. Your allowance resets at midnight.`
          : `Free plan allows ${FREE_PLAN_LIMITS.hourlyLimit} task per rolling hour.`;
        return res.status(429).json({ ok: false, ...result, message });
      }
      return res.status(200).json({ ok: true, enforcement: 'server_atomic', ...result });
    }
    return res.status(rpcRes.status || 500).json({
      ok: false,
      error: rpcRes.error || 'Failed to reserve task slot.',
    });
  }

  // Fallback check if only anon key is present (read-only verification, reports admin setup needed).
  const lookbackIso = new Date(Date.now() - 48 * 60 * 60 * 1000).toISOString();
  const eventsRes = await supabaseRestRequest(
    `/rest/v1/task_usage_events?user_id=eq.${encodeURIComponent(auth.user.id)}&started_at=gte.${encodeURIComponent(lookbackIso)}&order=started_at.desc`,
    { userToken: auth.token },
  );
  if (!eventsRes.ok) {
    return res.status(eventsRes.status).json({ ok: false, error: eventsRes.error });
  }
  const decision = checkReservationAllowed({
    events: Array.isArray(eventsRes.data) ? eventsRes.data : [],
    clientRequestId,
    nowMs: Date.now(),
    timeZone,
    limits: FREE_PLAN_LIMITS,
  });
  if (!decision.allowed) {
    return res.status(429).json({
      ok: false,
      allowed: false,
      reason: decision.reason,
      message: decision.message,
      next_eligible_at: decision.snapshot.nextEligibleAt,
      reset_at: decision.snapshot.dailyResetAt,
      snapshot: decision.snapshot,
    });
  }
  return res.status(200).json({
    ok: true,
    enforcement: 'server_read_check',
    allowed: true,
    duplicate: Boolean(decision.duplicate),
    local_date: formatLocalDate(Date.now(), timeZone),
    max_steps: maxSteps,
    snapshot: decision.snapshot,
  });
}
