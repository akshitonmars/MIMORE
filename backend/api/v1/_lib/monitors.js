/**
 * Recurring Monitors CRUD + Vercel Cron execution endpoint (`/cron/monitors`).
 * Runs due monitors using Desk's quick search/synthesis engine, compares against
 * `last_summary`, and sends FCM push notifications when something changed.
 */

import { randomUUID } from 'node:crypto';
import { verifyClientAuth } from './auth.js';
import { sendPushToUser } from './fcmPush.js';
import { getNeonSql, verifyNeonUser } from './neon.js';
import { runFastWebSearch } from './webEngine.js';

let monitorsTableReady = false;

const FREQUENCY_INTERVAL_MS = {
  '6h': 6 * 60 * 60 * 1000,
  daily: 24 * 60 * 60 * 1000,
  weekly: 7 * 24 * 60 * 60 * 1000,
};

async function ensureMonitorsTable(sql) {
  if (!sql || monitorsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.desk_monitors (
        monitor_id text PRIMARY KEY,
        owner_user_id uuid NOT NULL,
        title text NOT NULL,
        prompt text NOT NULL,
        frequency text NOT NULL DEFAULT 'daily',
        last_run_at timestamptz,
        last_summary text NOT NULL DEFAULT '',
        is_active boolean NOT NULL DEFAULT true,
        created_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    monitorsTableReady = true;
  } catch (err) {
    console.warn('[monitors] ensure table skipped:', String(err?.message || err).slice(0, 100));
  }
}

function normalizeFrequency(raw) {
  const f = String(raw || 'daily').trim().toLowerCase();
  return (f === '6h' || f === 'weekly') ? f : 'daily';
}

export async function handleListMonitors(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    const monitors = await sql`
      SELECT monitor_id, title, prompt, frequency, last_run_at, last_summary, is_active, created_at
      FROM public.desk_monitors
      WHERE owner_user_id = ${auth.user.id}::uuid
      ORDER BY created_at DESC
    `;
    return res.status(200).json({ ok: true, monitors });
  } catch (err) {
    console.warn('[monitors] list error:', String(err?.message || err).slice(0, 100));
    return res.status(503).json({ ok: false, error: 'Could not load monitors' });
  }
}

export async function handleCreateMonitor(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const body = req.body || {};
  const prompt = String(body.prompt || '').trim().slice(0, 500);
  const title = String(body.title || prompt.slice(0, 60)).trim().slice(0, 80);
  const frequency = normalizeFrequency(body.frequency);
  if (!prompt) return res.status(400).json({ ok: false, error: 'prompt is required' });

  const monitorId = `mon_${randomUUID().replace(/-/g, '').slice(0, 14)}`;
  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    const [row] = await sql`
      INSERT INTO public.desk_monitors (monitor_id, owner_user_id, title, prompt, frequency, is_active)
      VALUES (${monitorId}, ${auth.user.id}::uuid, ${title || 'Monitor'}, ${prompt}, ${frequency}, true)
      RETURNING monitor_id, title, prompt, frequency, last_run_at, last_summary, is_active, created_at
    `;
    return res.status(201).json({ ok: true, monitor: row });
  } catch (err) {
    console.warn('[monitors] create error:', String(err?.message || err).slice(0, 100));
    return res.status(503).json({ ok: false, error: 'Could not create monitor' });
  }
}

export async function handleUpdateMonitor(req, res) {
  if (req.method !== 'PATCH') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const monitorId = String(req.query?.id || req.body?.monitor_id || '').trim();
  if (!monitorId) return res.status(400).json({ ok: false, error: 'monitor id is required' });

  const body = req.body || {};
  const isActive = typeof body.is_active === 'boolean' ? body.is_active : null;
  const frequency = body.frequency ? normalizeFrequency(body.frequency) : null;
  const title = body.title ? String(body.title).trim().slice(0, 80) : null;

  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    const [row] = await sql`
      UPDATE public.desk_monitors
      SET is_active = COALESCE(${isActive}, is_active),
          frequency = COALESCE(${frequency}, frequency),
          title = COALESCE(${title}, title)
      WHERE monitor_id = ${monitorId} AND owner_user_id = ${auth.user.id}::uuid
      RETURNING monitor_id, title, prompt, frequency, last_run_at, last_summary, is_active, created_at
    `;
    if (!row) return res.status(404).json({ ok: false, error: 'Monitor not found' });
    return res.status(200).json({ ok: true, monitor: row });
  } catch (err) {
    console.warn('[monitors] update error:', String(err?.message || err).slice(0, 100));
    return res.status(503).json({ ok: false, error: 'Could not update monitor' });
  }
}

export async function handleDeleteMonitor(req, res) {
  if (req.method !== 'DELETE') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const monitorId = String(req.query?.id || '').trim();
  if (!monitorId) return res.status(400).json({ ok: false, error: 'monitor id is required' });

  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    await sql`
      DELETE FROM public.desk_monitors
      WHERE monitor_id = ${monitorId} AND owner_user_id = ${auth.user.id}::uuid
    `;
    return res.status(200).json({ ok: true, deleted: true });
  } catch (err) {
    console.warn('[monitors] delete error:', String(err?.message || err).slice(0, 100));
    return res.status(503).json({ ok: false, error: 'Could not delete monitor' });
  }
}

/**
 * Vercel Cron route (`GET /cron/monitors`), secured strictly by `CRON_SECRET`.
 */
export async function handleCronMonitors(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });

  const expected = String(process.env.CRON_SECRET || '').trim();
  const authHeader = String(req.headers?.authorization || '').trim();
  const headerSecret = String(req.headers?.['x-cron-secret'] || '').trim();
  const provided = authHeader.toLowerCase().startsWith('bearer ') ? authHeader.slice(7).trim() : headerSecret;
  if (!expected || provided !== expected) {
    return res.status(401).json({ ok: false, error: 'Unauthorized cron request' });
  }

  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    const active = await sql`
      SELECT monitor_id, owner_user_id::text AS owner_user_id, title, prompt, frequency, last_run_at, last_summary
      FROM public.desk_monitors
      WHERE is_active = true
      ORDER BY COALESCE(last_run_at, '1970-01-01'::timestamptz) ASC
      LIMIT 15
    `;

    const nowMs = Date.now();
    let checked = 0;
    let notified = 0;

    for (const mon of active) {
      const interval = FREQUENCY_INTERVAL_MS[mon.frequency] || FREQUENCY_INTERVAL_MS.daily;
      const lastMs = mon.last_run_at ? Date.parse(mon.last_run_at) : 0;
      if (lastMs > 0 && (nowMs - lastMs) < interval) continue;

      checked += 1;
      const hit = await runFastWebSearch(mon.prompt, process.env, { maxSources: 5, concise: true, timeoutMs: 8000 });
      const freshSummary = String(hit?.summary || '').trim().slice(0, 260);
      const prevSummary = String(mon.last_summary || '').trim();

      await sql`
        UPDATE public.desk_monitors
        SET last_run_at = now(), last_summary = ${freshSummary || prevSummary}
        WHERE monitor_id = ${mon.monitor_id}
      `;

      // Notify on meaningful change (or first concrete result)
      const changed = freshSummary && freshSummary.toLowerCase() !== prevSummary.toLowerCase();
      if (changed) {
        notified += 1;
        await sendPushToUser(
          mon.owner_user_id,
          {
            title: `Monitor update: ${mon.title}`,
            body: freshSummary.slice(0, 140),
            kind: 'monitor_alert',
            data: { monitor_id: mon.monitor_id },
          },
          { sql },
        );
      }
    }

    return res.status(200).json({ ok: true, checked, notified });
  } catch (err) {
    console.warn('[monitors] cron failed:', String(err?.message || err).slice(0, 120));
    return res.status(500).json({ ok: false, error: 'Cron run failed' });
  }
}

function verifyMonitorSecret(req) {
  const expected = String(process.env.MONITOR_SECRET || '').trim();
  if (!expected) return false;
  const authHeader = String(req.headers?.authorization || '').trim();
  const headerSecret = String(req.headers?.['x-monitor-secret'] || '').trim();
  const provided = authHeader.toLowerCase().startsWith('bearer ')
    ? authHeader.slice(7).trim()
    : headerSecret;
  return Boolean(provided && provided === expected);
}

/**
 * Internal endpoint for Modal worker (`GET /internal/monitors/due`), secured strictly by `MONITOR_SECRET`.
 */
export async function handleInternalDueMonitors(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyMonitorSecret(req)) {
    return res.status(401).json({ ok: false, error: 'Unauthorized monitor worker request' });
  }

  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    const active = await sql`
      SELECT monitor_id, owner_user_id::text AS owner_uid, title, prompt, frequency, last_run_at, last_summary
      FROM public.desk_monitors
      WHERE is_active = true
      ORDER BY COALESCE(last_run_at, '1970-01-01'::timestamptz) ASC
      LIMIT 40
    `;
    const nowMs = Date.now();
    const due = active.filter((mon) => {
      const interval = FREQUENCY_INTERVAL_MS[mon.frequency] || FREQUENCY_INTERVAL_MS.daily;
      const lastMs = mon.last_run_at ? Date.parse(mon.last_run_at) : 0;
      return lastMs === 0 || (nowMs - lastMs) >= interval;
    });
    return res.status(200).json({ ok: true, monitors: due });
  } catch (err) {
    console.warn('[monitors] internal due error:', String(err?.message || err).slice(0, 120));
    return res.status(500).json({ ok: false, error: 'Could not load due monitors' });
  }
}

/**
 * Internal endpoint for Modal worker (`POST /internal/monitors/report`), secured strictly by `MONITOR_SECRET`.
 * Updates `desk_monitors.last_summary`, saves a Desk update thread row if changed, and sends FCM push.
 */
export async function handleInternalReportMonitor(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyMonitorSecret(req)) {
    return res.status(401).json({ ok: false, error: 'Unauthorized monitor worker request' });
  }

  const body = req.body || {};
  const monitorId = String(body.monitor_id || '').trim();
  const summary = String(body.summary || '').trim().slice(0, 400);
  const changed = Boolean(body.changed);
  if (!monitorId) return res.status(400).json({ ok: false, error: 'monitor_id is required' });

  try {
    const sql = getNeonSql();
    await ensureMonitorsTable(sql);
    const [mon] = await sql`
      SELECT monitor_id, owner_user_id::text AS owner_uid, title, last_summary
      FROM public.desk_monitors
      WHERE monitor_id = ${monitorId}
      LIMIT 1
    `;
    if (!mon) return res.status(404).json({ ok: false, error: 'Monitor not found' });

    const nextSummary = summary || String(mon.last_summary || '');
    const meaningfullyChanged = changed || (
      summary && summary.toLowerCase() !== String(mon.last_summary || '').trim().toLowerCase()
    );

    await sql`
      UPDATE public.desk_monitors
      SET last_run_at = now(), last_summary = ${nextSummary}
      WHERE monitor_id = ${monitorId}
    `;

    let notified = false;
    if (meaningfullyChanged && summary) {
      notified = true;
      await sendPushToUser(
        mon.owner_uid,
        {
          title: `Monitor update: ${mon.title}`,
          body: summary.slice(0, 140),
          kind: 'monitor_alert',
          data: { monitor_id: monitorId },
        },
        { sql },
      );
    }

    return res.status(200).json({ ok: true, notified, changed: Boolean(meaningfullyChanged) });
  } catch (err) {
    console.warn('[monitors] internal report error:', String(err?.message || err).slice(0, 120));
    return res.status(500).json({ ok: false, error: 'Could not report monitor result' });
  }
}
