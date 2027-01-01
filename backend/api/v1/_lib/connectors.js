/**
 * Universal Tool Connectors Registry, OAuth Flow & AES-256-GCM Token Vault.
 * Supports: Gmail, Google Calendar, Google Drive, GitHub, Notion, Spotify, Slack, Todoist.
 *
 * Security:
 * - Tokens are encrypted server-side with AES-256-GCM using `process.env.CONNECTOR_ENCRYPTION_KEY`.
 * - Write/external actions are strictly separated from read-only tools and MUST pass through
 *   in-chat approval cards (`event: approval_required`) before execution.
 */

import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes } from 'node:crypto';
import { verifyClientAuth } from './auth.js';
import { getNeonConfig, getNeonSql, verifyNeonUser } from './neon.js';

let connectorsTableReady = false;

export const CONNECTOR_PROVIDERS = [
  {
    id: 'gmail',
    name: 'Gmail',
    summary: 'Search & summarize emails, create drafts, send emails',
    authUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenUrl: 'https://oauth2.googleapis.com/token',
    scopes: 'https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/gmail.compose https://www.googleapis.com/auth/gmail.send email',
    envClientId: 'GOOGLE_CLIENT_ID',
    envClientSecret: 'GOOGLE_CLIENT_SECRET',
    readTools: ['gmail_search'],
    writeTools: ['gmail_draft', 'gmail_send'],
  },
  {
    id: 'calendar',
    name: 'Google Calendar',
    summary: 'Check schedule, find free slots, create & update events',
    authUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenUrl: 'https://oauth2.googleapis.com/token',
    scopes: 'https://www.googleapis.com/auth/calendar.events https://www.googleapis.com/auth/calendar.readonly email',
    envClientId: 'GOOGLE_CLIENT_ID',
    envClientSecret: 'GOOGLE_CLIENT_SECRET',
    readTools: ['calendar_list'],
    writeTools: ['calendar_create', 'calendar_delete'],
  },
  {
    id: 'drive',
    name: 'Google Drive',
    summary: 'Search and read Docs, PDFs, and Sheets',
    authUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenUrl: 'https://oauth2.googleapis.com/token',
    scopes: 'https://www.googleapis.com/auth/drive.readonly email',
    envClientId: 'GOOGLE_CLIENT_ID',
    envClientSecret: 'GOOGLE_CLIENT_SECRET',
    readTools: ['drive_search'],
    writeTools: [],
  },
  {
    id: 'github',
    name: 'GitHub',
    summary: 'Inspect repos, issues & PRs, create issues and comments',
    authUrl: 'https://github.com/login/oauth/authorize',
    tokenUrl: 'https://github.com/login/oauth/access_token',
    scopes: 'repo read:user',
    envClientId: 'GITHUB_OAUTH_CLIENT_ID',
    envClientSecret: 'GITHUB_OAUTH_CLIENT_SECRET',
    readTools: ['github_read'],
    writeTools: ['github_create_issue'],
  },
  {
    id: 'notion',
    name: 'Notion',
    summary: 'Search workspace, read pages, create & append notes',
    authUrl: 'https://api.notion.com/v1/oauth/authorize',
    tokenUrl: 'https://api.notion.com/v1/oauth/token',
    scopes: '',
    envClientId: 'NOTION_CLIENT_ID',
    envClientSecret: 'NOTION_CLIENT_SECRET',
    readTools: ['notion_search'],
    writeTools: ['notion_create_page'],
  },
  {
    id: 'spotify',
    name: 'Spotify',
    summary: 'Search tracks & playlists, see playing, add to queue',
    authUrl: 'https://accounts.spotify.com/authorize',
    tokenUrl: 'https://accounts.spotify.com/api/token',
    scopes: 'user-read-currently-playing user-read-playback-state playlist-modify-public playlist-modify-private',
    envClientId: 'SPOTIFY_CLIENT_ID',
    envClientSecret: 'SPOTIFY_CLIENT_SECRET',
    readTools: ['spotify_search'],
    writeTools: ['spotify_add_playlist'],
  },
  {
    id: 'slack',
    name: 'Slack',
    summary: 'Read recent channel messages and post updates',
    authUrl: 'https://slack.com/oauth/v2/authorize',
    tokenUrl: 'https://slack.com/api/oauth.v2.access',
    scopes: 'channels:history channels:read chat:write',
    envClientId: 'SLACK_CLIENT_ID',
    envClientSecret: 'SLACK_CLIENT_SECRET',
    readTools: ['slack_read'],
    writeTools: ['slack_post_message'],
  },
  {
    id: 'todoist',
    name: 'Todoist',
    summary: 'List tasks, add new reminders, complete items',
    authUrl: 'https://todoist.com/oauth/authorize',
    tokenUrl: 'https://todoist.com/oauth/access_token',
    scopes: 'data:read_write',
    envClientId: 'TODOIST_CLIENT_ID',
    envClientSecret: 'TODOIST_CLIENT_SECRET',
    readTools: ['todoist_list'],
    writeTools: ['todoist_add_task'],
  },
];

export const WRITE_TOOLS_SET = new Set(CONNECTOR_PROVIDERS.flatMap((p) => p.writeTools));

function getProviderConfig(providerId) {
  return CONNECTOR_PROVIDERS.find((p) => p.id === String(providerId || '').toLowerCase()) || null;
}

function getProviderCreds(cfg, env = process.env) {
  const clientId = String(env[cfg.envClientId] || '').trim();
  const clientSecret = String(env[cfg.envClientSecret] || '').trim();
  return { clientId, clientSecret, configured: Boolean(clientId && clientSecret) };
}

function deriveEncryptionKey(env = process.env) {
  const raw = String(env.CONNECTOR_ENCRYPTION_KEY || '').trim();
  if (!raw) return null;
  if (/^[0-9a-f]{64}$/i.test(raw)) return Buffer.from(raw, 'hex');
  return createHash('sha256').update(raw).digest();
}

export function encryptSecret(plaintext, env = process.env) {
  const key = deriveEncryptionKey(env);
  if (!key) throw new Error('CONNECTOR_ENCRYPTION_KEY is not configured');
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  const encrypted = Buffer.concat([cipher.update(String(plaintext || ''), 'utf8'), cipher.final()]);
  const tag = cipher.getAuthTag();
  return `${iv.toString('base64url')}.${tag.toString('base64url')}.${encrypted.toString('base64url')}`;
}

export function decryptSecret(payload, env = process.env) {
  const key = deriveEncryptionKey(env);
  if (!key) throw new Error('CONNECTOR_ENCRYPTION_KEY is not configured');
  const parts = String(payload || '').split('.');
  if (parts.length !== 3) throw new Error('Invalid encrypted payload');
  const [ivB64, tagB64, dataB64] = parts;
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(ivB64, 'base64url'));
  decipher.setAuthTag(Buffer.from(tagB64, 'base64url'));
  const decrypted = Buffer.concat([decipher.update(Buffer.from(dataB64, 'base64url')), decipher.final()]);
  return decrypted.toString('utf8');
}

function signOAuthState(obj, env = process.env) {
  const key = String(env.CONNECTOR_ENCRYPTION_KEY || 'mimore-state-fallback').trim();
  const data = Buffer.from(JSON.stringify(obj), 'utf8').toString('base64url');
  const sig = createHmac('sha256', key).update(data).digest('base64url');
  return `${data}.${sig}`;
}

function verifyOAuthState(rawState, env = process.env) {
  const parts = String(rawState || '').split('.');
  if (parts.length !== 2) return null;
  const [data, sig] = parts;
  const key = String(env.CONNECTOR_ENCRYPTION_KEY || 'mimore-state-fallback').trim();
  const expected = createHmac('sha256', key).update(data).digest('base64url');
  if (sig !== expected) return null;
  try {
    const parsed = JSON.parse(Buffer.from(data, 'base64url').toString('utf8'));
    if (!parsed?.uid || !parsed?.provider || (Date.now() - Number(parsed.ts || 0) > 15 * 60 * 1000)) {
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}

function resolveCallbackUrl(req, providerId) {
  const base = String(process.env.APP_URL || '').trim().replace(/\/+$/, '')
    || (req?.headers?.host ? `https://${req.headers.host}` : 'https://backend-xi-three-47.vercel.app');
  return `${base}/connectors/${providerId}/callback`;
}

async function ensureConnectorsTable(sql) {
  if (!sql || connectorsTableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.user_connectors (
        owner_user_id uuid NOT NULL,
        provider text NOT NULL,
        access_token_enc text NOT NULL,
        refresh_token_enc text NOT NULL DEFAULT '',
        expires_at timestamptz,
        account_label text NOT NULL DEFAULT '',
        scopes text NOT NULL DEFAULT '',
        connected_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (owner_user_id, provider)
      )
    `;
    connectorsTableReady = true;
  } catch (err) {
    console.warn('[connectors] ensure table skipped:', String(err?.message || err).slice(0, 100));
  }
}

export async function getConnectedProvidersForUser(ownerUserId, { sql = null } = {}) {
  const uid = String(ownerUserId || '').trim();
  if (!uid) return [];
  const client = sql || (getNeonConfig().configured ? getNeonSql() : null);
  if (!client) return [];
  try {
    await ensureConnectorsTable(client);
    const rows = await client`
      SELECT provider, account_label, scopes, connected_at
      FROM public.user_connectors
      WHERE owner_user_id = ${uid}::uuid
    `;
    return rows;
  } catch {
    return [];
  }
}

export async function handleListConnectors(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const connectedRows = await getConnectedProvidersForUser(auth.user.id);
  const byId = new Map(connectedRows.map((r) => [r.provider, r]));
  const encryptionReady = Boolean(deriveEncryptionKey());

  const connectors = CONNECTOR_PROVIDERS.map((cfg) => {
    const creds = getProviderCreds(cfg);
    const saved = byId.get(cfg.id);
    const status = saved
      ? 'connected'
      : (creds.configured && encryptionReady ? 'available' : 'not_configured');
    return {
      id: cfg.id,
      name: cfg.name,
      summary: cfg.summary,
      status,
      account_label: saved?.account_label || '',
      connected_at: saved?.connected_at || null,
    };
  });

  return res.status(200).json({ ok: true, connectors });
}

export async function handleConnectorAuth(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  const providerId = String(req.query?.provider || '').trim().toLowerCase();
  const cfg = getProviderConfig(providerId);
  if (!cfg) return res.status(404).json({ ok: false, error: 'Unknown connector provider' });

  const reqWithOptionalQueryToken = (!req.headers?.authorization && !req.headers?.Authorization && req.query?.token)
    ? { ...req, headers: { ...(req.headers || {}), authorization: `Bearer ${String(req.query.token).trim()}` } }
    : req;
  const auth = await verifyNeonUser(reqWithOptionalQueryToken);
  const uid = auth.ok ? auth.user.id : '';
  if (!uid) {
    return res.status(401).json({ ok: false, error: 'Authorization Bearer token required to initiate OAuth' });
  }

  const creds = getProviderCreds(cfg);
  if (!creds.configured || !deriveEncryptionKey()) {
    return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(cfg.id)}&status=not_configured`);
  }

  const state = signOAuthState({ uid, provider: cfg.id, ts: Date.now() });
  const redirectUri = resolveCallbackUrl(req, cfg.id);
  const url = new URL(cfg.authUrl);
  url.searchParams.set('client_id', creds.clientId);
  url.searchParams.set('redirect_uri', redirectUri);
  url.searchParams.set('response_type', 'code');
  url.searchParams.set('state', state);
  if (cfg.scopes) url.searchParams.set('scope', cfg.scopes);
  if (cfg.id === 'gmail' || cfg.id === 'calendar' || cfg.id === 'drive') {
    url.searchParams.set('access_type', 'offline');
    url.searchParams.set('prompt', 'consent');
  }
  if (cfg.id === 'notion') {
    url.searchParams.set('owner', 'user');
  }

  return res.redirect(302, url.toString());
}

export async function handleConnectorCallback(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'Method not allowed' });
  const providerId = String(req.query?.provider || '').trim().toLowerCase();
  const cfg = getProviderConfig(providerId);
  const code = String(req.query?.code || '').trim();
  const rawState = String(req.query?.state || '').trim();
  const oauthError = String(req.query?.error || '').trim();

  if (!cfg || oauthError || !code) {
    return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(providerId || 'unknown')}&status=error`);
  }

  const verified = verifyOAuthState(rawState);
  if (!verified || verified.provider !== cfg.id) {
    return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(cfg.id)}&status=invalid_state`);
  }

  const creds = getProviderCreds(cfg);
  if (!creds.configured || !deriveEncryptionKey()) {
    return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(cfg.id)}&status=not_configured`);
  }

  try {
    const redirectUri = resolveCallbackUrl(req, cfg.id);
    const headers = { Accept: 'application/json' };
    let body;

    if (cfg.id === 'notion' || cfg.id === 'spotify') {
      const basic = Buffer.from(`${creds.clientId}:${creds.clientSecret}`).toString('base64');
      headers.Authorization = `Basic ${basic}`;
    }

    if (cfg.id === 'notion') {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify({ grant_type: 'authorization_code', code, redirect_uri: redirectUri });
    } else {
      headers['Content-Type'] = 'application/x-www-form-urlencoded';
      const params = new URLSearchParams({
        grant_type: 'authorization_code',
        code,
        redirect_uri: redirectUri,
        client_id: creds.clientId,
        client_secret: creds.clientSecret,
      });
      body = params.toString();
    }

    const tokenResp = await fetch(cfg.tokenUrl, {
      method: 'POST',
      headers,
      body,
      signal: AbortSignal.timeout(12000),
    });
    const tokenData = await tokenResp.json().catch(() => ({}));
    const accessToken = String(tokenData?.access_token || tokenData?.authed_user?.access_token || '').trim();
    if (!tokenResp.ok || !accessToken) {
      return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(cfg.id)}&status=token_error`);
    }

    const refreshToken = String(tokenData?.refresh_token || '').trim();
    const expiresIn = Number(tokenData?.expires_in || 0);
    const expiresAt = expiresIn > 0 ? new Date(Date.now() + expiresIn * 1000).toISOString() : null;
    const accountLabel = String(
      tokenData?.workspace_name
      || tokenData?.team?.name
      || tokenData?.owner?.user?.name
      || 'Connected',
    ).trim().slice(0, 80);

    const sql = getNeonSql();
    await ensureConnectorsTable(sql);
    await sql`
      INSERT INTO public.user_connectors (
        owner_user_id, provider, access_token_enc, refresh_token_enc,
        expires_at, account_label, scopes, connected_at
      )
      VALUES (
        ${verified.uid}::uuid, ${cfg.id},
        ${encryptSecret(accessToken)},
        ${refreshToken ? encryptSecret(refreshToken) : ''},
        ${expiresAt}, ${accountLabel}, ${String(cfg.scopes || '').slice(0, 400)}, now()
      )
      ON CONFLICT (owner_user_id, provider) DO UPDATE
      SET access_token_enc = EXCLUDED.access_token_enc,
          refresh_token_enc = CASE WHEN EXCLUDED.refresh_token_enc <> '' THEN EXCLUDED.refresh_token_enc ELSE public.user_connectors.refresh_token_enc END,
          expires_at = EXCLUDED.expires_at,
          account_label = EXCLUDED.account_label,
          connected_at = now()
    `;
    return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(cfg.id)}&status=ok`);
  } catch (err) {
    console.warn(`[connectors] callback error for ${cfg.id}:`, String(err?.message || err).slice(0, 120));
    return res.redirect(302, `mimore://oauth/callback?provider=${encodeURIComponent(cfg.id)}&status=error`);
  }
}

export async function handleDisconnectConnector(req, res) {
  if (req.method !== 'DELETE') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;
  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const providerId = String(req.query?.provider || '').trim().toLowerCase();
  if (!getProviderConfig(providerId)) return res.status(404).json({ ok: false, error: 'Unknown provider' });

  try {
    const sql = getNeonSql();
    await ensureConnectorsTable(sql);
    await sql`
      DELETE FROM public.user_connectors
      WHERE owner_user_id = ${auth.user.id}::uuid AND provider = ${providerId}
    `;
    return res.status(200).json({ ok: true, provider: providerId, status: 'available' });
  } catch (err) {
    console.warn('[connectors] disconnect failed:', String(err?.message || err).slice(0, 100));
    return res.status(503).json({ ok: false, error: 'Could not disconnect provider' });
  }
}

async function getDecryptedTokenForProvider(ownerUserId, providerId) {
  const sql = getNeonSql();
  await ensureConnectorsTable(sql);
  const [row] = await sql`
    SELECT access_token_enc FROM public.user_connectors
    WHERE owner_user_id = ${ownerUserId}::uuid AND provider = ${providerId}
    LIMIT 1
  `;
  if (!row?.access_token_enc) return '';
  return decryptSecret(row.access_token_enc);
}

/**
 * Executes a connected tool (read-only OR already-approved write action).
 */
export async function executeConnectorTool(ownerUserId, { provider, toolName, args = {} }) {
  try {
    const token = await getDecryptedTokenForProvider(ownerUserId, provider);
    if (!token) return { ok: false, error: `${provider} is not connected.` };
    const authHeaders = { Authorization: `Bearer ${token}`, Accept: 'application/json' };

    switch (toolName) {
      case 'gmail_search': {
        const q = encodeURIComponent(String(args.query || '').slice(0, 120));
        const r = await fetch(`https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=5&q=${q}`, { headers: authHeaders, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => ({}));
        return { ok: r.ok, provider, summary: `Found ${(data.messages || []).length} Gmail messages`, data };
      }
      case 'gmail_draft':
      case 'gmail_send': {
        const to = String(args.to || '').trim();
        const subject = String(args.subject || '').trim();
        const body = String(args.body || '').trim();
        const raw = Buffer.from(`To: ${to}\r\nSubject: ${subject}\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n${body}`).toString('base64url');
        const endpoint = toolName === 'gmail_draft'
          ? 'https://gmail.googleapis.com/gmail/v1/users/me/drafts'
          : 'https://gmail.googleapis.com/gmail/v1/users/me/messages/send';
        const payload = toolName === 'gmail_draft' ? { message: { raw } } : { raw };
        const r = await fetch(endpoint, { method: 'POST', headers: { ...authHeaders, 'Content-Type': 'application/json' }, body: JSON.stringify(payload), signal: AbortSignal.timeout(10000) });
        return { ok: r.ok, provider, summary: r.ok ? (toolName === 'gmail_draft' ? `Draft saved to Gmail for ${to}` : `Email sent to ${to}`) : `Gmail error HTTP ${r.status}` };
      }
      case 'calendar_list': {
        const now = encodeURIComponent(new Date().toISOString());
        const r = await fetch(`https://www.googleapis.com/calendar/v3/calendars/primary/events?timeMin=${now}&maxResults=8&singleEvents=true&orderBy=startTime`, { headers: authHeaders, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => ({}));
        const items = (data.items || []).map((e) => `${e.summary || 'Event'} (${e.start?.dateTime || e.start?.date || ''})`);
        return { ok: r.ok, provider, summary: items.length ? items.join('; ') : 'No upcoming events', data };
      }
      case 'calendar_create': {
        const r = await fetch('https://www.googleapis.com/calendar/v3/calendars/primary/events', {
          method: 'POST',
          headers: { ...authHeaders, 'Content-Type': 'application/json' },
          body: JSON.stringify({
            summary: String(args.title || 'Mimore Event'),
            description: String(args.description || ''),
            start: { dateTime: String(args.start || new Date().toISOString()) },
            end: { dateTime: String(args.end || new Date(Date.now() + 3600000).toISOString()) },
          }),
          signal: AbortSignal.timeout(10000),
        });
        return { ok: r.ok, provider, summary: r.ok ? `Created event "${args.title || 'Mimore Event'}"` : `Calendar error HTTP ${r.status}` };
      }
      case 'drive_search': {
        const r = await fetch(`https://www.googleapis.com/drive/v3/files?pageSize=8&fields=files(id,name,mimeType)`, { headers: authHeaders, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => ({}));
        return { ok: r.ok, provider, summary: `Found ${(data.files || []).length} Drive files`, data };
      }
      case 'github_read': {
        const r = await fetch('https://api.github.com/user/repos?per_page=8&sort=updated', { headers: { ...authHeaders, 'User-Agent': 'Mimore-Backend' }, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => []);
        return { ok: r.ok, provider, summary: Array.isArray(data) ? `Checked ${data.length} GitHub repos` : 'Checked GitHub', data };
      }
      case 'github_create_issue': {
        const repo = String(args.repo || '').trim();
        const r = await fetch(`https://api.github.com/repos/${repo}/issues`, {
          method: 'POST',
          headers: { ...authHeaders, 'User-Agent': 'Mimore-Backend', 'Content-Type': 'application/json' },
          body: JSON.stringify({ title: String(args.title || 'Issue'), body: String(args.body || '') }),
          signal: AbortSignal.timeout(10000),
        });
        return { ok: r.ok, provider, summary: r.ok ? `Created GitHub issue in ${repo}` : `GitHub error HTTP ${r.status}` };
      }
      case 'notion_search': {
        const r = await fetch('https://api.notion.com/v1/search', {
          method: 'POST',
          headers: { ...authHeaders, 'Notion-Version': '2022-06-28', 'Content-Type': 'application/json' },
          body: JSON.stringify({ query: String(args.query || ''), page_size: 5 }),
          signal: AbortSignal.timeout(9000),
        });
        const data = await r.json().catch(() => ({}));
        return { ok: r.ok, provider, summary: `Found ${(data.results || []).length} Notion pages`, data };
      }
      case 'todoist_list': {
        const r = await fetch('https://api.todoist.com/rest/v2/tasks', { headers: authHeaders, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => []);
        return { ok: r.ok, provider, summary: Array.isArray(data) ? `${data.length} Todoist tasks` : 'Checked Todoist', data };
      }
      case 'todoist_add_task': {
        const r = await fetch('https://api.todoist.com/rest/v2/tasks', {
          method: 'POST',
          headers: { ...authHeaders, 'Content-Type': 'application/json' },
          body: JSON.stringify({ content: String(args.content || args.title || 'Task') }),
          signal: AbortSignal.timeout(9000),
        });
        return { ok: r.ok, provider, summary: r.ok ? `Added Todoist task "${args.content || args.title}"` : `Todoist error HTTP ${r.status}` };
      }
      case 'slack_read': {
        const r = await fetch('https://slack.com/api/conversations.list?limit=5', { headers: authHeaders, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => ({}));
        return { ok: Boolean(r.ok && data.ok), provider, summary: `Checked ${(data.channels || []).length} Slack channels`, data };
      }
      case 'slack_post_message': {
        const r = await fetch('https://slack.com/api/chat.postMessage', {
          method: 'POST',
          headers: { ...authHeaders, 'Content-Type': 'application/json' },
          body: JSON.stringify({ channel: String(args.channel || ''), text: String(args.text || '') }),
          signal: AbortSignal.timeout(9000),
        });
        const data = await r.json().catch(() => ({}));
        return { ok: Boolean(r.ok && data.ok), provider, summary: data.ok ? 'Posted message to Slack' : `Slack error: ${data.error || r.status}` };
      }
      case 'spotify_search': {
        const q = encodeURIComponent(String(args.query || '').slice(0, 100));
        const r = await fetch(`https://api.spotify.com/v1/search?q=${q}&type=track&limit=5`, { headers: authHeaders, signal: AbortSignal.timeout(9000) });
        const data = await r.json().catch(() => ({}));
        return { ok: r.ok, provider, summary: `Found ${(data.tracks?.items || []).length} Spotify tracks`, data };
      }
      default:
        return { ok: false, error: `Unsupported tool: ${toolName}` };
    }
  } catch (err) {
    return { ok: false, error: String(err?.message || err).slice(0, 140) };
  }
}
