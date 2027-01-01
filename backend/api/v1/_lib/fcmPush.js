/**
 * Firebase Cloud Messaging (FCM) push notification service + token registry.
 * Reuses `FIREBASE_SERVICE_ACCOUNT` via firebase-admin. Fails silently if unconfigured.
 */

import admin from 'firebase-admin';
import { verifyClientAuth } from './auth.js';
import { getNeonConfig, getNeonSql, verifyNeonUser } from './neon.js';

let tableReady = false;

function initFirebaseAdminSafe() {
  if (admin.apps.length > 0) return true;
  const raw = String(process.env.FIREBASE_SERVICE_ACCOUNT || '').trim();
  if (!raw) return false;
  try {
    const serviceAccount = JSON.parse(raw);
    admin.initializeApp({
      credential: admin.credential.cert(serviceAccount),
    });
    return true;
  } catch (err) {
    console.warn('[fcmPush] Firebase Admin init skipped:', String(err?.message || err).slice(0, 120));
    return false;
  }
}

async function ensureFcmTable(sql) {
  if (!sql || tableReady) return;
  try {
    await sql`
      CREATE TABLE IF NOT EXISTS public.user_fcm_tokens (
        token text PRIMARY KEY,
        owner_user_id uuid NOT NULL,
        platform text NOT NULL DEFAULT 'android',
        updated_at timestamptz NOT NULL DEFAULT now()
      )
    `;
    tableReady = true;
  } catch (err) {
    console.warn('[fcmPush] ensure table skipped:', String(err?.message || err).slice(0, 100));
  }
}

export async function handleRegisterFcmToken(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, error: auth.error });

  const body = req.body || {};
  const token = String(body.token || body.fcm_token || '').trim();
  const platform = String(body.platform || 'android').trim().slice(0, 20);
  if (!token || token.length < 20 || token.length > 4096) {
    return res.status(400).json({ ok: false, error: 'Valid FCM token is required' });
  }

  try {
    const sql = getNeonSql();
    await ensureFcmTable(sql);
    await sql`
      INSERT INTO public.user_fcm_tokens (token, owner_user_id, platform, updated_at)
      VALUES (${token}, ${auth.user.id}::uuid, ${platform}, now())
      ON CONFLICT (token) DO UPDATE
      SET owner_user_id = EXCLUDED.owner_user_id,
          platform = EXCLUDED.platform,
          updated_at = now()
    `;
    return res.status(200).json({ ok: true });
  } catch (err) {
    console.warn('[fcmPush] register error:', String(err?.message || err).slice(0, 120));
    return res.status(503).json({ ok: false, error: 'Could not save notification token' });
  }
}

/**
 * Sends a push notification to all registered devices for `ownerUserId`.
 * Automatically cleans up invalid/unregistered tokens. Never throws.
 */
export async function sendPushToUser(
  ownerUserId,
  { title = 'Mimore', body = '', threadId = '', kind = 'update', data = {} } = {},
  { sql = null } = {},
) {
  const uid = String(ownerUserId || '').trim();
  if (!uid || !initFirebaseAdminSafe()) return { ok: false, sent: 0 };

  let client = sql;
  if (!client) {
    if (!getNeonConfig().configured) return { ok: false, sent: 0 };
    try {
      client = getNeonSql();
    } catch {
      return { ok: false, sent: 0 };
    }
  }

  try {
    await ensureFcmTable(client);
    const rows = await client`
      SELECT token FROM public.user_fcm_tokens
      WHERE owner_user_id = ${uid}::uuid
      ORDER BY updated_at DESC
      LIMIT 8
    `;
    const tokens = rows.map((r) => String(r.token || '').trim()).filter(Boolean);
    if (tokens.length === 0) return { ok: true, sent: 0 };

    const safeData = {
      kind: String(kind || 'update'),
      thread_id: String(threadId || ''),
      deep_link: threadId ? `mimore://thread/${threadId}` : 'mimore://home',
      ...Object.fromEntries(
        Object.entries(data || {}).map(([k, v]) => [String(k), String(v ?? '')]),
      ),
    };

    const resp = await admin.messaging().sendEachForMulticast({
      tokens,
      notification: {
        title: String(title || 'Mimore').slice(0, 90),
        body: String(body || '').slice(0, 220),
      },
      data: safeData,
      android: {
        priority: 'high',
        notification: {
          channelId: 'mimore_updates',
          defaultSound: true,
        },
      },
    });

    // Clean up stale tokens
    const stale = [];
    resp.responses.forEach((r, idx) => {
      if (!r.success) {
        const code = r.error?.code || '';
        if (code.includes('registration-token-not-registered') || code.includes('invalid-registration-token')) {
          stale.push(tokens[idx]);
        }
      }
    });
    for (const badToken of stale) {
      await client`DELETE FROM public.user_fcm_tokens WHERE token = ${badToken}`.catch(() => {});
    }

    return { ok: true, sent: resp.successCount };
  } catch (err) {
    console.warn('[fcmPush] send error:', String(err?.message || err).slice(0, 120));
    return { ok: false, sent: 0 };
  }
}
