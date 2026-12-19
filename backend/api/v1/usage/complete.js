import { verifyClientAuth } from '../_lib/auth.js';
import { getSupabaseConfig, supabaseRestRequest, verifySupabaseUser } from '../_lib/supabase.js';

const ALLOWED_STATUSES = new Set(['running', 'completed', 'failed', 'cancelled']);

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const cfg = getSupabaseConfig();
  if (!cfg.configured || !cfg.adminConfigured) {
    return res.status(503).json({
      ok: false,
      configured: cfg.configured,
      error: 'Server task completion sync requires SUPABASE_SERVICE_ROLE_KEY.',
    });
  }

  const auth = await verifySupabaseUser(req);
  if (!auth.ok) {
    return res.status(auth.status).json({ ok: false, error: auth.error });
  }

  const body = req.body || {};
  const clientRequestId = String(body.clientRequestId || body.client_request_id || '').trim();
  if (!clientRequestId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: clientRequestId' });
  }

  const rawStatus = String(body.status || 'completed').trim().toLowerCase();
  const status = ALLOWED_STATUSES.has(rawStatus) ? rawStatus : 'completed';
  const stepsUsed = Math.max(0, Math.min(30, Number(body.stepsUsed ?? body.steps_used ?? 0)));

  const patchRes = await supabaseRestRequest(
    `/rest/v1/task_usage_events?client_request_id=eq.${encodeURIComponent(clientRequestId)}&user_id=eq.${encodeURIComponent(auth.user.id)}`,
    {
      method: 'PATCH',
      useServiceRole: true,
      prefer: 'return=representation',
      body: {
        status,
        steps_used: stepsUsed,
        finished_at: status === 'running' ? null : new Date().toISOString(),
      },
    },
  );

  if (!patchRes.ok) {
    return res.status(patchRes.status).json({ ok: false, error: patchRes.error });
  }
  return res.status(200).json({
    ok: true,
    updated: Array.isArray(patchRes.data) ? patchRes.data[0] || null : patchRes.data,
  });
}
