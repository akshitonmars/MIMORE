/**
 * Per-user persistent Steel.dev browser profiles (`public.user_browser_profiles`).
 *
 * Allows each authenticated user (`owner_uid`) to sign into Google and third-party
 * sites once inside an interactive Steel session so Desk can reuse those saved cookies
 * safely across runs (read-only by default, `persistProfile: true` on sign-in flows).
 *
 * Security:
 * - Strict `owner_uid` isolation derived from verified Firebase ID token.
 * - NEVER logs `debugUrl` or tokenized viewer URLs.
 */

import { verifyClientAuth } from './auth.js';
import { isSafePublicHttpUrl } from './cloudflareBrowser.js';
import { getNeonConfig, getNeonSql, verifyNeonUser } from './neon.js';
import {
  buildViewerUrls,
  readPersistedSessionState,
  registerLiveSession,
  releaseLiveSession,
  releaseSteelSession,
  sendSteelCommands,
  upsertPersistedSessionState,
} from './steelBrowser.js';

const STEEL_API_BASE = 'https://api.steel.dev/v1';
const DEFAULT_START_URL = 'https://accounts.google.com';
const SAVE_POLL_INTERVAL_MS = 2000;
const SAVE_POLL_MAX_MS = 45000;
const SESSION_CREATE_TIMEOUT_MS = 18000;
const PROFILE_FETCH_TIMEOUT_MS = 8000;

let browserProfilesTableReady = false;

function resolveSql(sqlOverride = null) {
  if (sqlOverride) return sqlOverride;
  try {
    if (!getNeonConfig().configured) return null;
    return getNeonSql();
  } catch {
    return null;
  }
}

export function sanitizeProfileId(raw) {
  const s = String(raw || '').trim();
  if (!s || s.length > 128) return '';
  if (!/^[a-zA-Z0-9_-]+$/.test(s)) return '';
  return s;
}

export function sanitizeSessionId(raw) {
  const s = String(raw || '').trim();
  if (!s || s.length > 160) return '';
  if (!/^[a-zA-Z0-9_-]+$/.test(s)) return '';
  return s;
}

export async function ensureBrowserProfilesTable(sql) {
  if (!sql || browserProfilesTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.user_browser_profiles (
        owner_uid uuid PRIMARY KEY,
        steel_profile_id text NOT NULL DEFAULT '',
        status text NOT NULL DEFAULT 'none' CHECK (status IN ('ready', 'uploading', 'none')),
        account_hint text NOT NULL DEFAULT 'Google & saved sites',
        last_used_at timestamptz,
        updated_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    browserProfilesTableReady = true;
  } catch (err) {
    console.warn('[browserProfiles] ensure table skipped:', String(err?.message || err).slice(0, 120));
  }
}

export async function getUserBrowserProfile(ownerUid, { sql = null } = {}) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return null;
  try {
    await ensureBrowserProfilesTable(client);
    const [row] = await client`
      SELECT owner_uid::text AS owner_uid, steel_profile_id, status, account_hint, last_used_at, updated_at
      FROM public.user_browser_profiles
      WHERE owner_uid = ${uid}::uuid
      LIMIT 1
    `;
    if (!row) return null;
    return {
      owner_uid: row.owner_uid,
      steel_profile_id: sanitizeProfileId(row.steel_profile_id),
      status: row.status === 'ready' || row.status === 'uploading' ? row.status : 'none',
      account_hint: String(row.account_hint || 'Google & saved sites'),
      last_used_at: row.last_used_at ? new Date(row.last_used_at).toISOString() : null,
      updated_at: row.updated_at ? new Date(row.updated_at).toISOString() : null,
    };
  } catch (err) {
    console.warn('[browserProfiles] get failed:', String(err?.message || err).slice(0, 100));
    return null;
  }
}

export async function upsertUserBrowserProfile(
  ownerUid,
  { steelProfileId = '', status = 'none', accountHint = 'Google & saved sites', touchLastUsed = false } = {},
  { sql = null } = {},
) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return false;
  const cleanProfileId = sanitizeProfileId(steelProfileId);
  const safeStatus = status === 'ready' || status === 'uploading' ? status : 'none';
  const safeHint = String(accountHint || 'Google & saved sites').trim().slice(0, 80) || 'Google & saved sites';
  try {
    await ensureBrowserProfilesTable(client);
    if (touchLastUsed) {
      await client`
        INSERT INTO public.user_browser_profiles (owner_uid, steel_profile_id, status, account_hint, last_used_at, updated_at)
        VALUES (${uid}::uuid, ${cleanProfileId}, ${safeStatus}, ${safeHint}, now(), now())
        ON CONFLICT (owner_uid) DO UPDATE
        SET steel_profile_id = EXCLUDED.steel_profile_id,
            status = EXCLUDED.status,
            account_hint = EXCLUDED.account_hint,
            last_used_at = now(),
            updated_at = now()
      `;
    } else {
      await client`
        INSERT INTO public.user_browser_profiles (owner_uid, steel_profile_id, status, account_hint, updated_at)
        VALUES (${uid}::uuid, ${cleanProfileId}, ${safeStatus}, ${safeHint}, now())
        ON CONFLICT (owner_uid) DO UPDATE
        SET steel_profile_id = EXCLUDED.steel_profile_id,
            status = EXCLUDED.status,
            account_hint = EXCLUDED.account_hint,
            updated_at = now()
      `;
    }
    return true;
  } catch (err) {
    console.warn('[browserProfiles] upsert failed:', String(err?.message || err).slice(0, 100));
    return false;
  }
}

export async function touchUserBrowserProfileLastUsed(ownerUid, { sql = null } = {}) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return false;
  try {
    await ensureBrowserProfilesTable(client);
    await client`
      UPDATE public.user_browser_profiles
      SET last_used_at = now(), updated_at = now()
      WHERE owner_uid = ${uid}::uuid
    `;
    return true;
  } catch {
    return false;
  }
}

export async function clearUserBrowserProfile(ownerUid, { sql = null } = {}) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return false;
  try {
    await ensureBrowserProfilesTable(client);
    await client`
      DELETE FROM public.user_browser_profiles
      WHERE owner_uid = ${uid}::uuid
    `;
    return true;
  } catch (err) {
    console.warn('[browserProfiles] clear failed:', String(err?.message || err).slice(0, 100));
    return false;
  }
}

export async function fetchSteelProfile(
  profileId,
  { env = process.env, fetchImpl = fetch, timeoutMs = PROFILE_FETCH_TIMEOUT_MS } = {},
) {
  const id = sanitizeProfileId(profileId);
  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!id) return { ok: false, status: 400, notFound: false, error: 'Invalid profile_id' };
  if (!apiKey) return { ok: false, status: 503, notFound: false, error: 'STEEL_API_KEY not configured' };

  try {
    const resp = await fetchImpl(`${STEEL_API_BASE}/profiles/${encodeURIComponent(id)}`, {
      method: 'GET',
      headers: {
        'steel-api-key': apiKey,
        Accept: 'application/json',
      },
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (resp.status === 404) {
      return { ok: false, status: 404, notFound: true, error: 'Profile not found' };
    }
    const data = await resp.json().catch(() => null);
    if (!resp.ok) {
      return { ok: false, status: resp.status, notFound: false, error: `HTTP ${resp.status}` };
    }
    return {
      ok: true,
      status: resp.status,
      notFound: false,
      profile: data,
      profileStatus: String(data?.status || '').trim().toUpperCase(),
    };
  } catch (err) {
    return { ok: false, status: 502, notFound: false, error: String(err?.message || err).slice(0, 120) };
  }
}

/**
 * GET /connectors/browser-profile
 * Checks saved profile status and auto-clears if Steel returns 404 (30-day inactivity expiry).
 */
export async function handleGetBrowserProfile(
  req,
  res,
  { env = process.env, fetchImpl = fetch, sql = null, verifyUserFn = verifyNeonUser, verifyClientFn = verifyClientAuth } = {},
) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const row = await getUserBrowserProfile(auth.user.id, { sql });
  if (!row || !row.steel_profile_id || row.status === 'none') {
    return res.status(200).json({
      ok: true,
      connected: false,
      status: 'none',
      account_hint: '',
      last_used_at: null,
    });
  }

  // Verify live state with Steel when STEEL_API_KEY is configured.
  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (apiKey) {
    const check = await fetchSteelProfile(row.steel_profile_id, { env, fetchImpl });
    if (check.notFound) {
      await clearUserBrowserProfile(auth.user.id, { sql });
      return res.status(200).json({
        ok: true,
        connected: false,
        status: 'none',
        account_hint: '',
        last_used_at: null,
      });
    }
    if (check.ok) {
      if (check.profileStatus === 'READY' && row.status !== 'ready') {
        await upsertUserBrowserProfile(
          auth.user.id,
          { steelProfileId: row.steel_profile_id, status: 'ready', accountHint: row.account_hint },
          { sql },
        );
        return res.status(200).json({
          ok: true,
          connected: true,
          status: 'ready',
          account_hint: row.account_hint,
          last_used_at: row.last_used_at,
        });
      }
      if (check.profileStatus === 'UPLOADING') {
        return res.status(200).json({
          ok: true,
          connected: false,
          status: 'uploading',
          account_hint: row.account_hint,
          last_used_at: row.last_used_at,
        });
      }
    }
  }

  return res.status(200).json({
    ok: true,
    connected: row.status === 'ready',
    status: row.status,
    account_hint: row.account_hint,
    last_used_at: row.last_used_at,
  });
}

/**
 * POST /connectors/browser-profile/session
 * Opens a headful persistent Steel session aimed at `start_url` (default Google Sign-In)
 * so the user can authenticate interactively and save cookies via `/save`.
 */
export async function handleCreateBrowserProfileSession(
  req,
  res,
  { env = process.env, fetchImpl = fetch, sql = null, verifyUserFn = verifyNeonUser, verifyClientFn = verifyClientAuth } = {},
) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const apiKey = String(env.STEEL_API_KEY || '').trim();
  if (!apiKey) {
    return res.status(503).json({ ok: false, error: 'Browser sign-in is not configured right now.' });
  }

  const body = req.body || {};
  const rawStart = String(body.start_url || body.startUrl || DEFAULT_START_URL).trim();
  const startUrl = isSafePublicHttpUrl(rawStart) ? rawStart : DEFAULT_START_URL;

  const existing = await getUserBrowserProfile(auth.user.id, { sql });
  const existingProfileId = existing?.status === 'ready' ? existing.steel_profile_id : '';
  if (existing?.status === 'uploading') {
    return res.status(409).json({
      ok: false,
      status: 'uploading',
      error: 'Your saved browser is still finishing up. Try again in a few seconds.',
    });
  }

  const createOnce = async (attachProfileId) => {
    const payload = {
      ...(attachProfileId ? { profileId: attachProfileId } : {}),
      persistProfile: true,
      blockAds: false,
      dimensions: { width: 1280, height: 800 },
      timeout: 300000,
      inactivityTimeout: 180000,
      debugConfig: { interactive: true, systemCursor: true },
      stealthConfig: { humanizeInteractions: true },
    };
    const resp = await fetchImpl(`${STEEL_API_BASE}/sessions`, {
      method: 'POST',
      headers: {
        'steel-api-key': apiKey,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(SESSION_CREATE_TIMEOUT_MS),
    });
    const text = await resp.text().catch(() => '');
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      data = null;
    }
    return { resp, data, text };
  };

  try {
    let attempt = await createOnce(existingProfileId);

    // Handle 404 (expired after 30 days) by clearing and retrying fresh without profileId.
    if (existingProfileId && attempt.resp.status === 404) {
      console.warn(`[browserProfiles] profile ${existingProfileId} returned 404; clearing and creating fresh session.`);
      await clearUserBrowserProfile(auth.user.id, { sql });
      attempt = await createOnce('');
    } else if (existingProfileId && attempt.resp.status === 409) {
      return res.status(409).json({
        ok: false,
        status: 'uploading',
        error: 'Your saved browser is still finishing up. Try again in a few seconds.',
      });
    }

    if (!attempt.resp.ok) {
      console.warn(`[browserProfiles] session create HTTP ${attempt.resp.status}: ${String(attempt.text || '').slice(0, 120)}`);
      return res.status(502).json({ ok: false, error: 'Could not start secure browser session.' });
    }

    const session = attempt.data || {};
    const sessionId = sanitizeSessionId(session.id);
    const profileId = sanitizeProfileId(session.profileId || existingProfileId);
    const { interactiveUrl } = buildViewerUrls(session.debugUrl);

    if (!sessionId || !profileId || !interactiveUrl) {
      if (sessionId) {
        await releaseSteelSession(sessionId, { env, fetchImpl });
      }
      return res.status(502).json({ ok: false, error: 'Incomplete browser session returned.' });
    }

    // Register ownership so Cancel/Back (`POST /desk/session/control` release) succeeds cleanly.
    registerLiveSession(sessionId, { ownerUserId: auth.user.id });
    await upsertPersistedSessionState(sessionId, {
      ownerUserId: auth.user.id,
      status: 'running',
      currentUrl: startUrl,
      sql,
    });

    // Immediately navigate to `start_url` (default Google Sign-In)
    const nav = await sendSteelCommands(
      sessionId,
      [{ command: 'navigate', url: startUrl }],
      { env, fetchImpl },
    );
    if (!nav.ok) {
      console.warn(`[browserProfiles] initial navigate warning for ${sessionId}: ${nav.error || nav.status}`);
    }

    return res.status(200).json({
      ok: true,
      session_id: sessionId,
      profile_id: profileId,
      interactive_url: interactiveUrl,
    });
  } catch (err) {
    console.warn('[browserProfiles] session create exception:', String(err?.message || err).slice(0, 120));
    return res.status(502).json({ ok: false, error: 'Could not reach browser service.' });
  }
}

/**
 * POST /connectors/browser-profile/save
 * Releases the interactive session (triggering Steel profile upload), marks `uploading`,
 * and polls Steel every 2s (up to 45s) until `status === "READY"`.
 */
export async function handleSaveBrowserProfile(
  req,
  res,
  {
    env = process.env,
    fetchImpl = fetch,
    sql = null,
    pollIntervalMs = SAVE_POLL_INTERVAL_MS,
    maxWaitMs = SAVE_POLL_MAX_MS,
    sleepFn = (ms) => new Promise((r) => setTimeout(r, ms)),
    verifyUserFn = verifyNeonUser,
    verifyClientFn = verifyClientAuth,
  } = {},
) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const body = req.body || {};
  const sessionId = sanitizeSessionId(body.session_id || body.sessionId);
  const profileId = sanitizeProfileId(body.profile_id || body.profileId);
  if (!sessionId || !profileId) {
    return res.status(400).json({ ok: false, error: 'Missing required fields: session_id and profile_id' });
  }

  // Enforce ownership if session is registered in `desk_live_sessions`
  const persisted = await readPersistedSessionState(sessionId, { sql });
  if (persisted && persisted.ownerUserId && persisted.ownerUserId !== auth.user.id) {
    return res.status(403).json({ ok: false, error: 'Forbidden' });
  }

  // Steel only writes browser state to the profile upon session release.
  await releaseLiveSession(sessionId, { ownerUserId: auth.user.id, env, fetchImpl, sql });
  await upsertUserBrowserProfile(
    auth.user.id,
    { steelProfileId: profileId, status: 'uploading', accountHint: 'Google & saved sites' },
    { sql },
  );

  const deadline = Date.now() + Math.max(0, maxWaitMs);
  while (true) {
    const check = await fetchSteelProfile(profileId, { env, fetchImpl });
    if (check.ok && check.profileStatus === 'READY') {
      await upsertUserBrowserProfile(
        auth.user.id,
        { steelProfileId: profileId, status: 'ready', accountHint: 'Google & saved sites', touchLastUsed: true },
        { sql },
      );
      return res.status(200).json({
        ok: true,
        connected: true,
        status: 'ready',
        last_used_at: new Date().toISOString(),
      });
    }
    if (check.notFound) {
      await clearUserBrowserProfile(auth.user.id, { sql });
      return res.status(502).json({ ok: false, status: 'none', error: 'Browser profile could not be found after saving.' });
    }
    if (check.ok && (check.profileStatus === 'FAILED' || check.profileStatus === 'ERROR')) {
      await upsertUserBrowserProfile(
        auth.user.id,
        { steelProfileId: '', status: 'none' },
        { sql },
      );
      return res.status(502).json({ ok: false, status: 'none', error: 'Browser profile failed to save. Please try again.' });
    }
    if (Date.now() >= deadline) {
      return res.status(200).json({
        ok: true,
        connected: false,
        status: 'uploading',
      });
    }
    await sleepFn(Math.min(pollIntervalMs, Math.max(50, deadline - Date.now())));
  }
}

/**
 * DELETE /connectors/browser-profile
 * Unlinks the user's saved profile row so the next session starts completely clean.
 */
export async function handleDeleteBrowserProfile(
  req,
  res,
  { env = process.env, sql = null, verifyUserFn = verifyNeonUser, verifyClientFn = verifyClientAuth } = {},
) {
  if (req.method !== 'DELETE') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  await clearUserBrowserProfile(auth.user.id, { sql });
  return res.status(200).json({
    ok: true,
    connected: false,
    status: 'none',
  });
}
