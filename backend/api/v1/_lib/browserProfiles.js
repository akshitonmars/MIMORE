/**
 * Portable AES-256-GCM encrypted per-user browser profiles (`public.user_browser_profiles`).
 *
 * Uses E2B Desktop (`@e2b/desktop`) for Two-Step "Clean Chrome" Google Sign-In
 * (plain headed Chrome with NO `--remote-debugging-port` / CDP flags so Google
 * does NOT trigger `v3/signin/rejected`), encrypts the resulting Chrome profile
 * archive (`mimore_profile.tar.gz`) & optional Playwright `storageState` in our own
 * database using `PROFILE_ENCRYPTION_KEY`, and kills every sandbox immediately in `finally`.
 *
 * Security:
 * - Strict `owner_uid` isolation derived from verified Firebase ID token.
 * - NEVER returns raw cookies, storageState, or decrypted archive bytes to the Android client.
 * - NEVER logs tokenized stream URLs or secret keys.
 */

import { createCipheriv, createDecipheriv, createHash, randomBytes } from 'node:crypto';
import { verifyClientAuth } from './auth.js';
import {
  createE2BCleanChromeSession,
  keepAliveE2BSandbox,
  killE2BSandbox,
  saveE2BProfileArchive,
  typeInE2BSession,
} from './browserProvider.js';
import { isSafePublicHttpUrl } from './cloudflareBrowser.js';
import { getNeonConfig, getNeonSql, verifyNeonUser } from './neon.js';
import { readPersistedSessionState, upsertPersistedSessionState } from './steelBrowser.js';

const DEFAULT_START_URL = 'https://accounts.google.com';
let browserProfilesTableReady = false;
let userVmsTableReady = false;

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

export function deriveProfileKey(env = process.env) {
  const raw = String(env.PROFILE_ENCRYPTION_KEY || '').trim();
  if (!raw) return null;
  if (/^[0-9a-f]{64}$/i.test(raw)) return Buffer.from(raw, 'hex');
  return createHash('sha256').update(raw).digest();
}

export function encryptProfileBuffer(plainBuffer, env = process.env) {
  const key = deriveProfileKey(env);
  if (!key) throw new Error('PROFILE_ENCRYPTION_KEY is not configured');
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  const enc = Buffer.concat([cipher.update(Buffer.from(plainBuffer)), cipher.final()]);
  const tag = cipher.getAuthTag();
  return `${iv.toString('base64url')}.${tag.toString('base64url')}.${enc.toString('base64url')}`;
}

export function decryptProfileBuffer(encoded, env = process.env) {
  const key = deriveProfileKey(env);
  if (!key) throw new Error('PROFILE_ENCRYPTION_KEY is not configured');
  const parts = String(encoded || '').split('.');
  if (parts.length !== 3) throw new Error('Invalid encrypted profile payload');
  const [ivB64, tagB64, dataB64] = parts;
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(ivB64, 'base64url'));
  decipher.setAuthTag(Buffer.from(tagB64, 'base64url'));
  return Buffer.concat([decipher.update(Buffer.from(dataB64, 'base64url')), decipher.final()]);
}

export async function ensureBrowserProfilesTable(sql) {
  if (!sql || browserProfilesTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.user_browser_profiles (
        owner_uid uuid PRIMARY KEY,
        steel_profile_id text NOT NULL DEFAULT '',
        storage_state_enc text NOT NULL DEFAULT '',
        profile_archive_enc text NOT NULL DEFAULT '',
        profile_archive_path text NOT NULL DEFAULT '',
        provider text NOT NULL DEFAULT 'e2b',
        status text NOT NULL DEFAULT 'none' CHECK (status IN ('ready', 'uploading', 'none')),
        account_hint text NOT NULL DEFAULT 'Google & saved sites',
        last_used_at timestamptz,
        updated_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    await sql`
      ALTER TABLE public.user_browser_profiles
        ADD COLUMN IF NOT EXISTS storage_state_enc text NOT NULL DEFAULT '',
        ADD COLUMN IF NOT EXISTS profile_archive_enc text NOT NULL DEFAULT '',
        ADD COLUMN IF NOT EXISTS profile_archive_path text NOT NULL DEFAULT '',
        ADD COLUMN IF NOT EXISTS provider text NOT NULL DEFAULT 'e2b'
    `.catch(() => {});
    browserProfilesTableReady = true;
  } catch (err) {
    console.warn('[browserProfiles] ensure table skipped:', String(err?.message || err).slice(0, 120));
  }
}

export async function getUserBrowserProfile(ownerUid, { sql = null, includeEncrypted = false } = {}) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return null;
  try {
    await ensureBrowserProfilesTable(client);
    const [row] = includeEncrypted
      ? await client`
          SELECT owner_uid::text AS owner_uid, steel_profile_id, storage_state_enc,
                 profile_archive_enc, profile_archive_path, provider, status,
                 account_hint, last_used_at, updated_at
          FROM public.user_browser_profiles
          WHERE owner_uid = ${uid}::uuid
          LIMIT 1
        `
      : await client`
          SELECT owner_uid::text AS owner_uid, steel_profile_id, provider, status,
                 account_hint, last_used_at, updated_at,
                 (octet_length(storage_state_enc) > 0 OR octet_length(profile_archive_enc) > 0 OR profile_archive_path <> '' OR steel_profile_id <> '') AS has_snapshot
          FROM public.user_browser_profiles
          WHERE owner_uid = ${uid}::uuid
          LIMIT 1
        `;
    if (!row) return null;
    return {
      owner_uid: row.owner_uid,
      steel_profile_id: sanitizeProfileId(row.steel_profile_id),
      provider: String(row.provider || 'e2b'),
      status: row.status === 'ready' || row.status === 'uploading' ? row.status : 'none',
      account_hint: String(row.account_hint || 'Google & saved sites'),
      has_snapshot: includeEncrypted
        ? Boolean(row.storage_state_enc || row.profile_archive_enc || row.profile_archive_path || row.steel_profile_id)
        : Boolean(row.has_snapshot),
      ...(includeEncrypted
        ? {
            storage_state_enc: String(row.storage_state_enc || ''),
            profile_archive_enc: String(row.profile_archive_enc || ''),
            profile_archive_path: String(row.profile_archive_path || ''),
          }
        : {}),
      last_used_at: row.last_used_at ? new Date(row.last_used_at).toISOString() : null,
      updated_at: row.updated_at ? new Date(row.updated_at).toISOString() : null,
    };
  } catch (err) {
    console.warn('[browserProfiles] get failed:', String(err?.message || err).slice(0, 100));
    return null;
  }
}

export async function loadDecryptedProfileData(ownerUid, { env = process.env, sql = null } = {}) {
  const row = await getUserBrowserProfile(ownerUid, { sql, includeEncrypted: true });
  if (!row || row.status !== 'ready') return null;

  let archiveBuffer = null;
  let storageState = null;

  if (row.profile_archive_enc) {
    try {
      archiveBuffer = decryptProfileBuffer(row.profile_archive_enc, env);
    } catch (err) {
      console.warn('[browserProfiles] archive decrypt skipped:', String(err?.message || err).slice(0, 80));
    }
  }
  if (row.storage_state_enc) {
    try {
      const jsonText = decryptProfileBuffer(row.storage_state_enc, env).toString('utf8');
      storageState = JSON.parse(jsonText);
    } catch (err) {
      console.warn('[browserProfiles] storageState decrypt skipped:', String(err?.message || err).slice(0, 80));
    }
  }

  return {
    steelProfileId: row.steel_profile_id || '',
    archiveBuffer,
    storageState,
    provider: row.provider,
  };
}

export async function upsertUserBrowserProfile(
  ownerUid,
  {
    steelProfileId = '',
    storageStateEnc = null,
    profileArchiveEnc = null,
    profileArchivePath = null,
    provider = 'e2b',
    status = 'none',
    accountHint = 'Google & saved sites',
    touchLastUsed = false,
  } = {},
  { sql = null } = {},
) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return false;
  const cleanProfileId = sanitizeProfileId(steelProfileId);
  const safeStatus = status === 'ready' || status === 'uploading' ? status : 'none';
  const safeHint = String(accountHint || 'Google & saved sites').trim().slice(0, 80) || 'Google & saved sites';
  const safeProvider = provider === 'steel' ? 'steel' : 'e2b';
  try {
    await ensureBrowserProfilesTable(client);
    await client`
      INSERT INTO public.user_browser_profiles (
        owner_uid, steel_profile_id, storage_state_enc, profile_archive_enc,
        profile_archive_path, provider, status, account_hint, last_used_at, updated_at
      )
      VALUES (
        ${uid}::uuid, ${cleanProfileId},
        ${storageStateEnc ?? ''}, ${profileArchiveEnc ?? ''}, ${profileArchivePath ?? ''},
        ${safeProvider}, ${safeStatus}, ${safeHint},
        ${touchLastUsed ? new Date().toISOString() : null}, now()
      )
      ON CONFLICT (owner_uid) DO UPDATE
      SET steel_profile_id = CASE WHEN EXCLUDED.steel_profile_id <> '' THEN EXCLUDED.steel_profile_id ELSE public.user_browser_profiles.steel_profile_id END,
          storage_state_enc = CASE WHEN ${storageStateEnc !== null} THEN EXCLUDED.storage_state_enc ELSE public.user_browser_profiles.storage_state_enc END,
          profile_archive_enc = CASE WHEN ${profileArchiveEnc !== null} THEN EXCLUDED.profile_archive_enc ELSE public.user_browser_profiles.profile_archive_enc END,
          profile_archive_path = CASE WHEN ${profileArchivePath !== null} THEN EXCLUDED.profile_archive_path ELSE public.user_browser_profiles.profile_archive_path END,
          provider = EXCLUDED.provider,
          status = EXCLUDED.status,
          account_hint = EXCLUDED.account_hint,
          last_used_at = CASE WHEN ${touchLastUsed} THEN now() ELSE public.user_browser_profiles.last_used_at END,
          updated_at = now()
    `;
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

export async function ensureUserVmsTable(sql) {
  if (!sql || userVmsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.user_vms (
        owner_uid uuid PRIMARY KEY,
        sandbox_id text NOT NULL,
        status text NOT NULL DEFAULT 'paused' CHECK (status IN ('running', 'paused', 'none')),
        updated_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    userVmsTableReady = true;
  } catch (err) {
    console.warn('[browserProfiles] ensure user_vms skipped:', String(err?.message || err).slice(0, 120));
  }
}

export async function getUserVm(ownerUid, { sql = null } = {}) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return null;
  try {
    await ensureUserVmsTable(client);
    const [row] = await client`
      SELECT owner_uid::text AS owner_uid, sandbox_id, status, updated_at
      FROM public.user_vms
      WHERE owner_uid = ${uid}::uuid
      LIMIT 1
    `;
    if (!row) return null;
    const cleanId = sanitizeSessionId(row.sandbox_id);
    if (!cleanId) return null;
    return {
      owner_uid: row.owner_uid,
      sandbox_id: cleanId,
      status: row.status === 'running' || row.status === 'paused' ? row.status : 'none',
      updated_at: row.updated_at ? new Date(row.updated_at).toISOString() : null,
    };
  } catch (err) {
    console.warn('[browserProfiles] get user_vms failed:', String(err?.message || err).slice(0, 100));
    return null;
  }
}

export async function upsertUserVm(ownerUid, { sandboxId = '', status = 'paused' } = {}, { sql = null } = {}) {
  const uid = String(ownerUid || '').trim();
  const cleanId = sanitizeSessionId(sandboxId);
  const client = resolveSql(sql);
  if (!uid || !cleanId || !client) return false;
  const safeStatus = status === 'running' || status === 'paused' ? status : 'none';
  try {
    await ensureUserVmsTable(client);
    await client`
      INSERT INTO public.user_vms (owner_uid, sandbox_id, status, updated_at)
      VALUES (${uid}::uuid, ${cleanId}, ${safeStatus}, now())
      ON CONFLICT (owner_uid) DO UPDATE
      SET sandbox_id = EXCLUDED.sandbox_id,
          status = EXCLUDED.status,
          updated_at = now()
    `;
    return true;
  } catch (err) {
    console.warn('[browserProfiles] upsert user_vms failed:', String(err?.message || err).slice(0, 100));
    return false;
  }
}

export async function clearUserVm(ownerUid, { sql = null } = {}) {
  const uid = String(ownerUid || '').trim();
  const client = resolveSql(sql);
  if (!uid || !client) return false;
  try {
    await ensureUserVmsTable(client);
    await client`
      DELETE FROM public.user_vms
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
    await clearUserVm(uid, { sql: client });
    return true;
  } catch (err) {
    console.warn('[browserProfiles] clear failed:', String(err?.message || err).slice(0, 100));
    return false;
  }
}

/**
 * GET /browser-profile
 * Returns status only — never exposes encrypted cookies or archives.
 */
export async function handleGetBrowserProfile(
  req,
  res,
  { env = process.env, sql = null, verifyUserFn = verifyNeonUser, verifyClientFn = verifyClientAuth } = {},
) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const row = await getUserBrowserProfile(auth.user.id, { sql });
  const isReady = Boolean(row && row.status === 'ready' && row.has_snapshot);
  return res.status(200).json({
    ok: true,
    connected: isReady,
    status: isReady ? 'ready' : 'none',
    last_used_at: row?.last_used_at || null,
  });
}

/**
 * POST /browser-profile/session
 * Starts an E2B Desktop sandbox with plain headed Chrome (NO CDP/automation flags),
 * restores any existing decrypted `mimore_profile.tar.gz`, and returns an authenticated stream URL.
 */
export async function handleCreateBrowserProfileSession(
  req,
  res,
  {
    env = process.env,
    sql = null,
    createCleanChromeFn = createE2BCleanChromeSession,
    verifyUserFn = verifyNeonUser,
    verifyClientFn = verifyClientAuth,
  } = {},
) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  if (!String(env.E2B_API_KEY || '').trim()) {
    return res.status(503).json({ ok: false, error: 'Clean browser sign-in is not configured right now.' });
  }

  const body = req.body || {};
  const rawStart = String(body.start_url || body.startUrl || DEFAULT_START_URL).trim();
  const startUrl = isSafePublicHttpUrl(rawStart) ? rawStart : DEFAULT_START_URL;

  // Restore existing encrypted archive if available (fall back cleanly if decrypt fails)
  let archiveBuffer = null;
  try {
    const decrypted = await loadDecryptedProfileData(auth.user.id, { env, sql });
    archiveBuffer = decrypted?.archiveBuffer || null;
  } catch {
    archiveBuffer = null;
  }

  const created = await createCleanChromeFn({ startUrl, archiveBuffer, env });
  if (!created?.ok || !created.session_id || !created.live_url) {
    return res.status(created?.status === 503 ? 503 : 502).json({
      ok: false,
      error: created?.error || 'Could not open clean browser.',
    });
  }

  await upsertPersistedSessionState(created.session_id, {
    ownerUserId: auth.user.id,
    status: 'running',
    currentUrl: startUrl,
    sql,
  });

  return res.status(200).json({
    ok: true,
    session_id: created.session_id,
    live_url: created.live_url,
    interactive_url: created.live_url,
    provider: 'e2b',
  });
}

/**
 * POST /browser-profile/save
 * Gracefully stops Chrome, packs `/tmp/mimore_profile`, encrypts with AES-256-GCM
 * (`PROFILE_ENCRYPTION_KEY`), stores under `owner_uid`, and kills the E2B sandbox.
 */
export async function handleSaveBrowserProfile(
  req,
  res,
  {
    env = process.env,
    sql = null,
    saveArchiveFn = saveE2BProfileArchive,
    verifyUserFn = verifyNeonUser,
    verifyClientFn = verifyClientAuth,
  } = {},
) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const sessionId = sanitizeSessionId(req.body?.session_id || req.body?.sessionId);
  if (!sessionId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: session_id' });
  }
  if (!deriveProfileKey(env)) {
    await killE2BSandbox(sessionId, { env }).catch(() => {});
    return res.status(503).json({ ok: false, error: 'PROFILE_ENCRYPTION_KEY is not configured.' });
  }

  // Enforce ownership if recorded in `desk_live_sessions`
  const persisted = await readPersistedSessionState(sessionId, { sql });
  if (persisted && persisted.ownerUserId && persisted.ownerUserId !== auth.user.id) {
    return res.status(403).json({ ok: false, error: 'Forbidden' });
  }

  const saved = await saveArchiveFn(sessionId, { env });
  if (!saved?.ok || !saved.archiveBuffer) {
    return res.status(saved?.status || 502).json({
      ok: false,
      ...(saved?.code ? { code: saved.code } : {}),
      error: saved?.error || 'Could not save browser login.',
    });
  }

  const MAX_ARCHIVE_ENC_BYTES = 18_000_000;
  let archiveEnc = encryptProfileBuffer(saved.archiveBuffer, env);
  let archiveStored = true;
  if (archiveEnc.length > MAX_ARCHIVE_ENC_BYTES) {
    console.warn(`[browserProfiles] archive too large for Neon (${archiveEnc.length} bytes); storing storageState + paused VM only`);
    archiveEnc = null;
    archiveStored = false;
  }
  const storageStateEnc = saved.storageState
    ? encryptProfileBuffer(Buffer.from(JSON.stringify(saved.storageState), 'utf8'), env)
    : null;
  const savedProfileRow = await upsertUserBrowserProfile(
    auth.user.id,
    {
      ...(archiveEnc !== null ? { profileArchiveEnc: archiveEnc } : {}),
      ...(storageStateEnc ? { storageStateEnc } : {}),
      provider: 'e2b',
      status: 'ready',
      touchLastUsed: true,
    },
    { sql },
  );
  if (saved.paused !== false) {
    await upsertUserVm(auth.user.id, { sandboxId: sessionId, status: 'paused' }, { sql });
  } else {
    await clearUserVm(auth.user.id, { sql });
  }
  await upsertPersistedSessionState(sessionId, {
    ownerUserId: auth.user.id,
    status: 'released',
    sql,
  });

  if (!savedProfileRow && saved.paused === false) {
    return res.status(502).json({ ok: false, error: 'Could not persist browser login profile.' });
  }

  return res.status(200).json({
    ok: true,
    connected: true,
    status: 'ready',
    archive_stored: archiveStored,
    vm_paused: saved.paused !== false,
    has_storage_state: Boolean(storageStateEnc),
    last_used_at: new Date().toISOString(),
  });
}

/**
 * POST /browser-profile/cancel
 * Immediately kills the E2B Desktop sandbox without overwriting saved logins.
 */
export async function handleCancelBrowserProfileSession(
  req,
  res,
  {
    env = process.env,
    sql = null,
    killSandboxFn = killE2BSandbox,
    verifyUserFn = verifyNeonUser,
    verifyClientFn = verifyClientAuth,
  } = {},
) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const sessionId = sanitizeSessionId(req.body?.session_id || req.body?.sessionId);
  if (!sessionId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: session_id' });
  }

  const persisted = await readPersistedSessionState(sessionId, { sql });
  if (persisted && persisted.ownerUserId && persisted.ownerUserId !== auth.user.id) {
    return res.status(403).json({ ok: false, error: 'Forbidden' });
  }

  await killSandboxFn(sessionId, { env });
  const existingVm = await getUserVm(auth.user.id, { sql });
  if (existingVm?.sandbox_id === sessionId) {
    await clearUserVm(auth.user.id, { sql });
  }
  await upsertPersistedSessionState(sessionId, {
    ownerUserId: auth.user.id,
    status: 'released',
    sql,
  });

  return res.status(200).json({ ok: true, cancelled: true });
}

/**
 * POST /browser-profile/keepalive
 * Connects to the active E2B sandbox and extends its timeout to 15 minutes (900_000ms)
 * so the VM never expires while the user is signing in or checking 2FA.
 */
export async function handleKeepAliveBrowserProfileSession(
  req,
  res,
  {
    env = process.env,
    sql = null,
    keepAliveFn = keepAliveE2BSandbox,
    verifyUserFn = verifyNeonUser,
    verifyClientFn = verifyClientAuth,
  } = {},
) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientFn(req, res, env)) return;
  const auth = await verifyUserFn(req, env);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const sessionId = sanitizeSessionId(req.body?.session_id || req.body?.sessionId);
  if (!sessionId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: session_id' });
  }

  const persisted = await readPersistedSessionState(sessionId, { sql });
  if (persisted && persisted.ownerUserId && persisted.ownerUserId !== auth.user.id) {
    return res.status(403).json({ ok: false, error: 'Forbidden' });
  }

  const out = await keepAliveFn(sessionId, { timeoutMs: 900_000, env });
  if (!out?.ok) {
    return res.status(out?.status || 502).json({ ok: false, error: out?.error || 'Could not extend session.' });
  }
  return res.status(200).json({ ok: true, timeout_ms: 900_000 });
}

/**
 * POST /browser-profile/input
 * Types text / special key into the active E2B Clean Chrome session.
 * CRITICAL PRIVACY RULE: Strictly owner-isolated; NEVER logs or persists req.body or text.
 */
export async function handleBrowserProfileInput(
  req,
  res,
  {
    env = process.env,
    sql = null,
    typeFn = typeInE2BSession,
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
  if (!sessionId) {
    return res.status(400).json({ ok: false, error: 'Missing required field: session_id' });
  }

  const persisted = await readPersistedSessionState(sessionId, { sql });
  if (persisted && persisted.ownerUserId && persisted.ownerUserId !== auth.user.id) {
    return res.status(403).json({ ok: false, error: 'Forbidden' });
  }

  const out = await typeFn(sessionId, {
    text: typeof body.text === 'string' ? body.text : '',
    pressEnter: Boolean(body.press_enter || body.pressEnter),
    key: typeof body.key === 'string' ? body.key : '',
    env,
  });
  if (!out?.ok) {
    return res.status(out?.status || 502).json({ ok: false, error: out?.error || 'Could not send input.' });
  }
  return res.status(200).json({ ok: true });
}

/**
 * DELETE /browser-profile
 * Deletes the encrypted profile record & archive for `owner_uid`.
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
