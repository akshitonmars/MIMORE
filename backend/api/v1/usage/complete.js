import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';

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

  try {
    const sql = getNeonSql();
    const [updated] = await sql`
      UPDATE public.task_usage_events
      SET status = ${status},
          steps_used = ${stepsUsed},
          finished_at = CASE WHEN ${status} = 'running' THEN NULL ELSE now() END
      WHERE client_request_id = ${clientRequestId}
        AND user_id = ${auth.user.id}::uuid
      RETURNING *
    `;
    if (!updated) return res.status(404).json({ ok: false, error: 'Task usage event not found.' });
    return res.status(200).json({ ok: true, updated });
  } catch {
    return res.status(503).json({ ok: false, error: 'Neon task completion sync is unavailable.' });
  }
}
