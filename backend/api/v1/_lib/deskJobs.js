/**
 * Persistent Desk Background Jobs, Tool Approvals, and Compliance Report endpoints.
 * - desk_jobs: allows background runs to finish when user minimizes app, and lets
 *   Android reattach via GET /desk/job/:threadId with zero restart.
 * - Explicit stop: POST /desk/job/stop
 * - Approvals: POST /desk/approval/:approvalId (approve | cancel)
 * - Feedback reports: POST /feedback/report (Google Play generative AI compliance)
 */

import { randomUUID } from 'node:crypto';
import { verifyClientAuth } from './auth.js';
import { getNeonConfig, getNeonSql, verifyNeonUser } from './neon.js';
import { releaseLiveSession } from './steelBrowser.js';

let jobsTableReady = false;
let approvalsTableReady = false;
let reportsTableReady = false;

const inMemoryJobs = new Map();
const inMemoryApprovals = new Map();

function resolveSqlSafe(override = null) {
  if (override) return override;
  try {
    if (!getNeonConfig().configured) return null;
    return getNeonSql();
  } catch {
    return null;
  }
}

async function ensureJobsTable(sql) {
  if (!sql || jobsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.desk_jobs (
        job_id text PRIMARY KEY,
        thread_id text NOT NULL,
        owner_user_id uuid NOT NULL,
        status text NOT NULL DEFAULT 'running',
        current_step text NOT NULL DEFAULT 'Thinking',
        steel_session_id text NOT NULL DEFAULT '',
        session_id text NOT NULL DEFAULT '',
        provider text NOT NULL DEFAULT 'steel',
        live_urls jsonb NOT NULL DEFAULT '{}'::jsonb,
        partial_markdown text NOT NULL DEFAULT '',
        final_markdown text NOT NULL DEFAULT '',
        sources jsonb NOT NULL DEFAULT '[]'::jsonb,
        follow_ups jsonb NOT NULL DEFAULT '[]'::jsonb,
        thread_title text NOT NULL DEFAULT '',
        updated_at timestamptz NOT NULL DEFAULT now()
      )
    `
    await sql`
      ALTER TABLE public.desk_jobs
        ADD COLUMN IF NOT EXISTS provider text NOT NULL DEFAULT 'steel',
        ADD COLUMN IF NOT EXISTS session_id text NOT NULL DEFAULT ''
    `.catch(() => {})
    jobsTableReady = true;
  } catch (err) {
    console.warn('[deskJobs] ensure jobs table skipped:', String(err?.message || err).slice(0, 100));
  }
}

async function ensureApprovalsTable(sql) {
  if (!sql || approvalsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.desk_approvals (
        approval_id text PRIMARY KEY,
        job_id text NOT NULL DEFAULT '',
        thread_id text NOT NULL DEFAULT '',
        owner_user_id uuid NOT NULL,
        provider text NOT NULL,
        tool_name text NOT NULL,
        action_title text NOT NULL,
        summary_fields jsonb NOT NULL DEFAULT '[]'::jsonb,
        payload_json jsonb NOT NULL DEFAULT '{}'::jsonb,
        status text NOT NULL DEFAULT 'pending',
        decision_result jsonb NOT NULL DEFAULT '{}'::jsonb,
        created_at timestamptz NOT NULL DEFAULT now(),
        decided_at timestamptz
      )
    `;
    approvalsTableReady = true;
  } catch (err) {
    console.warn('[deskJobs] ensure approvals table skipped:', String(err?.message || err).slice(0, 100));
  }
}

async function ensureReportsTable(sql) {
  if (!sql || reportsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.feedback_reports (
        report_id text PRIMARY KEY,
        owner_user_id uuid NOT NULL,
        thread_id text NOT NULL DEFAULT '',
        message_id text NOT NULL DEFAULT '',
        reason text NOT NULL,
        note text NOT NULL DEFAULT '',
        excerpt text NOT NULL DEFAULT '',
        created_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    reportsTableReady = true;
  } catch (err) {
    console.warn('[deskJobs] ensure reports table skipped:', String(err?.message || err).slice(0, 100));
  }
}

export async function createOrUpdateDeskJob(job, { sql = null } = {}) {
  if (!job?.job_id || !job?.owner_user_id) return null;
  const resolvedSessionId = String(job.session_id || job.steel_session_id || '');
  const resolvedProvider = job.provider === 'e2b' ? 'e2b' : 'steel';
  const record = {
    job_id: String(job.job_id),
    thread_id: String(job.thread_id || ''),
    owner_user_id: String(job.owner_user_id),
    status: String(job.status || 'running'),
    current_step: String(job.current_step || 'Thinking').slice(0, 140),
    provider: resolvedProvider,
    session_id: resolvedSessionId,
    steel_session_id: resolvedSessionId,
    live_urls: job.live_urls || {},
    partial_markdown: String(job.partial_markdown || '').slice(0, 20000),
    final_markdown: String(job.final_markdown || '').slice(0, 30000),
    sources: Array.isArray(job.sources) ? job.sources.slice(0, 24) : [],
    follow_ups: Array.isArray(job.follow_ups) ? job.follow_ups.slice(0, 5) : [],
    thread_title: String(job.thread_title || '').slice(0, 100),
    updated_at: new Date().toISOString(),
  };
  inMemoryJobs.set(record.job_id, record);

  const client = resolveSqlSafe(sql);
  if (!client) return record;
  try {
    await ensureJobsTable(client);
    await client`
      INSERT INTO public.desk_jobs (
        job_id, thread_id, owner_user_id, status, current_step,
        provider, session_id, steel_session_id, live_urls, partial_markdown, final_markdown,
        sources, follow_ups, thread_title, updated_at
      )
      VALUES (
        ${record.job_id}, ${record.thread_id}, ${record.owner_user_id}::uuid,
        ${record.status}, ${record.current_step}, ${record.provider}, ${record.session_id}, ${record.steel_session_id},
        ${JSON.stringify(record.live_urls)}::jsonb,
        ${record.partial_markdown}, ${record.final_markdown},
        ${JSON.stringify(record.sources)}::jsonb,
        ${JSON.stringify(record.follow_ups)}::jsonb,
        ${record.thread_title}, now()
      )
      ON CONFLICT (job_id) DO UPDATE
      SET status = CASE WHEN public.desk_jobs.status = 'stopped' THEN 'stopped' ELSE EXCLUDED.status END,
          current_step = EXCLUDED.current_step,
          provider = EXCLUDED.provider,
          session_id = CASE WHEN EXCLUDED.session_id <> '' THEN EXCLUDED.session_id ELSE public.desk_jobs.session_id END,
          steel_session_id = CASE WHEN EXCLUDED.steel_session_id <> '' THEN EXCLUDED.steel_session_id ELSE public.desk_jobs.steel_session_id END,
          live_urls = CASE WHEN EXCLUDED.live_urls <> '{}'::jsonb THEN EXCLUDED.live_urls ELSE public.desk_jobs.live_urls END,
          partial_markdown = EXCLUDED.partial_markdown,
          final_markdown = CASE WHEN EXCLUDED.final_markdown <> '' THEN EXCLUDED.final_markdown ELSE public.desk_jobs.final_markdown END,
          sources = CASE WHEN jsonb_array_length(EXCLUDED.sources) > 0 THEN EXCLUDED.sources ELSE public.desk_jobs.sources END,
          follow_ups = CASE WHEN jsonb_array_length(EXCLUDED.follow_ups) > 0 THEN EXCLUDED.follow_ups ELSE public.desk_jobs.follow_ups END,
          thread_title = CASE WHEN EXCLUDED.thread_title <> '' THEN EXCLUDED.thread_title ELSE public.desk_jobs.thread_title END,
          updated_at = now()
    `;
  } catch (err) {
    console.warn('[deskJobs] upsert failed:', String(err?.message || err).slice(0, 100));
  }
  return record;
}

export async function isDeskJobStopped(jobId, { sql = null } = {}) {
  const id = String(jobId || '').trim();
  if (!id) return false;
  if (inMemoryJobs.get(id)?.status === 'stopped') return true;
  const client = resolveSqlSafe(sql);
  if (!client) return false;
  try {
    await ensureJobsTable(client);
    const [row] = await client`SELECT status FROM public.desk_jobs WHERE job_id = ${id} LIMIT 1`;
    if (row?.status === 'stopped') {
      const mem = inMemoryJobs.get(id);
      if (mem) mem.status = 'stopped';
      return true;
    }
  } catch {
    // ignore
  }
  return false;
}

export async function getLatestDeskJobForThread(ownerUserId, threadId, { sql = null } = {}) {
  const uid = String(ownerUserId || '').trim();
  const tid = String(threadId || '').trim();
  if (!uid || !tid) return null;
  const client = resolveSqlSafe(sql);
  if (client) {
    try {
      await ensureJobsTable(client);
      const [row] = await client`
        SELECT job_id, thread_id, status, current_step, provider,
               COALESCE(NULLIF(session_id, ''), steel_session_id) AS session_id,
               steel_session_id,
               live_urls, partial_markdown, final_markdown, sources, follow_ups,
               thread_title, updated_at
        FROM public.desk_jobs
        WHERE owner_user_id = ${uid}::uuid AND thread_id = ${tid}
        ORDER BY updated_at DESC
        LIMIT 1
      `;
      if (row) return row;
    } catch {
      // fall back to in-memory
    }
  }
  const matches = [...inMemoryJobs.values()]
    .filter((j) => j.owner_user_id === uid && j.thread_id === tid)
    .sort((a, b) => Date.parse(b.updated_at) - Date.parse(a.updated_at));
  return matches[0] || null;
}

export async function handleGetDeskJob(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const threadId = String(req.query?.threadId || req.query?.thread_id || '').trim();
  if (!threadId) return res.status(400).json({ ok: false, error: 'Missing threadId' });

  const job = await getLatestDeskJobForThread(auth.user.id, threadId);
  if (!job) return res.status(404).json({ ok: false, error: 'No active or recent job found for thread' });
  return res.status(200).json({ ok: true, job });
}

export async function handleStopDeskJob(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const body = req.body || {};
  const jobId = String(body.job_id || body.jobId || '').trim();
  const threadId = String(body.thread_id || body.threadId || '').trim();
  if (!jobId && !threadId) {
    return res.status(400).json({ ok: false, error: 'Missing job_id or thread_id' });
  }

  let releasedSessionId = '';
  for (const j of inMemoryJobs.values()) {
    if (j.owner_user_id === auth.user.id && ((jobId && j.job_id === jobId) || (threadId && j.thread_id === threadId && j.status === 'running'))) {
      j.status = 'stopped';
      if (j.steel_session_id) releasedSessionId = j.steel_session_id;
    }
  }

  const client = resolveSqlSafe();
  if (client) {
    try {
      await ensureJobsTable(client);
      const rows = jobId
        ? await client`
            UPDATE public.desk_jobs
            SET status = 'stopped', current_step = 'Stopped', updated_at = now()
            WHERE job_id = ${jobId} AND owner_user_id = ${auth.user.id}::uuid
            RETURNING steel_session_id
          `
        : await client`
            UPDATE public.desk_jobs
            SET status = 'stopped', current_step = 'Stopped', updated_at = now()
            WHERE thread_id = ${threadId} AND owner_user_id = ${auth.user.id}::uuid
              AND status IN ('running', 'waiting_for_user', 'waiting_for_approval')
            RETURNING steel_session_id
          `;
      if (!releasedSessionId && rows[0]?.steel_session_id) {
        releasedSessionId = rows[0].steel_session_id;
      }
    } catch (err) {
      console.warn('[deskJobs] stop DB error:', String(err?.message || err).slice(0, 100));
    }
  }

  if (releasedSessionId) {
    await releaseLiveSession(releasedSessionId, { ownerUserId: auth.user.id }).catch(() => {});
  }
  return res.status(200).json({ ok: true, status: 'stopped' });
}

export async function createApprovalRequest(
  {
    jobId = '',
    threadId = '',
    ownerUserId,
    provider,
    toolName,
    actionTitle,
    summaryFields = [],
    payload = {},
  },
  { sql = null } = {},
) {
  const approvalId = `apr_${randomUUID().replace(/-/g, '').slice(0, 16)}`;
  const entry = {
    approval_id: approvalId,
    job_id: String(jobId || ''),
    thread_id: String(threadId || ''),
    owner_user_id: String(ownerUserId || ''),
    provider: String(provider || ''),
    tool_name: String(toolName || ''),
    action_title: String(actionTitle || 'Approve action').slice(0, 120),
    summary_fields: Array.isArray(summaryFields) ? summaryFields.slice(0, 8) : [],
    payload_json: payload || {},
    status: 'pending',
    decision_result: {},
    waiters: [],
  };
  inMemoryApprovals.set(approvalId, entry);

  const client = resolveSqlSafe(sql);
  if (client) {
    try {
      await ensureApprovalsTable(client);
      await client`
        INSERT INTO public.desk_approvals (
          approval_id, job_id, thread_id, owner_user_id, provider,
          tool_name, action_title, summary_fields, payload_json, status
        )
        VALUES (
          ${approvalId}, ${entry.job_id}, ${entry.thread_id}, ${entry.owner_user_id}::uuid,
          ${entry.provider}, ${entry.tool_name}, ${entry.action_title},
          ${JSON.stringify(entry.summary_fields)}::jsonb,
          ${JSON.stringify(entry.payload_json)}::jsonb, 'pending'
        )
      `;
    } catch (err) {
      console.warn('[deskJobs] create approval failed:', String(err?.message || err).slice(0, 100));
    }
  }
  return entry;
}

export async function waitForApprovalDecision(
  approvalId,
  { signal = null, maxWaitMs = 180_000, pollIntervalMs = 1000, sql = null } = {},
) {
  const id = String(approvalId || '').trim();
  const entry = inMemoryApprovals.get(id);
  if (entry && entry.status !== 'pending') {
    return { status: entry.status, decision: entry.status === 'approved' ? 'approve' : 'cancel' };
  }

  return new Promise((resolve) => {
    let settled = false;
    let pollTimer = null;
    const finish = (decision, status) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (pollTimer) clearInterval(pollTimer);
      if (signal && onAbort) {
        try { signal.removeEventListener('abort', onAbort); } catch {}
      }
      resolve({ decision, status });
    };
    const onAbort = () => finish('cancel', 'cancelled');
    const timer = setTimeout(() => finish('cancel', 'timeout'), Math.max(500, maxWaitMs));
    if (signal) signal.addEventListener('abort', onAbort, { once: true });
    if (entry) entry.waiters.push((d) => finish(d, d === 'approve' ? 'approved' : 'cancelled'));

    const client = resolveSqlSafe(sql);
    if (client) {
      pollTimer = setInterval(async () => {
        if (settled) return;
        try {
          const [row] = await client`
            SELECT status FROM public.desk_approvals WHERE approval_id = ${id} LIMIT 1
          `;
          if (row && row.status && row.status !== 'pending') {
            finish(row.status === 'approved' || row.status === 'executed' ? 'approve' : 'cancel', row.status);
          }
        } catch {
          // ignore transient poll error
        }
      }, Math.max(300, pollIntervalMs));
    }
  });
}

export async function handleDeskApprovalDecision(req, res, { executeApprovedTool = null } = {}) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const approvalId = String(req.query?.approvalId || req.body?.approval_id || '').trim();
  const decision = String(req.body?.decision || '').trim().toLowerCase();
  if (!approvalId || (decision !== 'approve' && decision !== 'cancel')) {
    return res.status(400).json({ ok: false, error: 'approvalId and decision (approve|cancel) are required' });
  }

  let approval = inMemoryApprovals.get(approvalId);
  const client = resolveSqlSafe();
  if (!approval && client) {
    try {
      await ensureApprovalsTable(client);
      const [row] = await client`
        SELECT * FROM public.desk_approvals WHERE approval_id = ${approvalId} LIMIT 1
      `;
      if (row) approval = row;
    } catch {}
  }
  if (!approval) return res.status(404).json({ ok: false, error: 'Approval request not found' });
  if (approval.owner_user_id && approval.owner_user_id !== auth.user.id) {
    return res.status(403).json({ ok: false, error: 'Forbidden' });
  }

  const nextStatus = decision === 'approve' ? 'approved' : 'cancelled';
  if (client) {
    try {
      await ensureApprovalsTable(client);
      await client`
        UPDATE public.desk_approvals
        SET status = ${nextStatus}, decided_at = now()
        WHERE approval_id = ${approvalId} AND owner_user_id = ${auth.user.id}::uuid
      `;
    } catch {}
  }

  let toolResult = null;
  if (decision === 'approve' && typeof executeApprovedTool === 'function') {
    toolResult = await executeApprovedTool(auth.user.id, approval);
    const finalStatus = toolResult?.ok ? 'executed' : 'failed';
    if (client) {
      await client`
        UPDATE public.desk_approvals
        SET status = ${finalStatus}, decision_result = ${JSON.stringify(toolResult || {})}::jsonb
        WHERE approval_id = ${approvalId} AND owner_user_id = ${auth.user.id}::uuid
      `.catch(() => {});
    }
  }

  const mem = inMemoryApprovals.get(approvalId);
  if (mem) {
    mem.status = nextStatus;
    const waiters = mem.waiters.splice(0, mem.waiters.length);
    for (const fn of waiters) {
      try { fn(decision); } catch {}
    }
  }

  return res.status(200).json({ ok: true, approval_id: approvalId, status: nextStatus, result: toolResult });
}

export async function handleFeedbackReport(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const body = req.body || {};
  const reason = String(body.reason || 'inaccurate').trim().slice(0, 80);
  const note = String(body.note || '').trim().slice(0, 600);
  const threadId = String(body.thread_id || body.threadId || '').trim().slice(0, 80);
  const messageId = String(body.message_id || body.messageId || '').trim().slice(0, 80);
  const excerpt = String(body.excerpt || '').trim().slice(0, 400);
  const reportId = `rpt_${randomUUID().replace(/-/g, '').slice(0, 14)}`;

  try {
    const client = getNeonSql();
    await ensureReportsTable(client);
    await client`
      INSERT INTO public.feedback_reports (report_id, owner_user_id, thread_id, message_id, reason, note, excerpt)
      VALUES (${reportId}, ${auth.user.id}::uuid, ${threadId}, ${messageId}, ${reason}, ${note}, ${excerpt})
    `;
    return res.status(200).json({ ok: true, report_id: reportId });
  } catch (err) {
    console.warn('[deskJobs] report save failed:', String(err?.message || err).slice(0, 100));
    return res.status(503).json({ ok: false, error: 'Could not submit report right now' });
  }
}
