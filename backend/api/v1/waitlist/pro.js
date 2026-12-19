import { verifyClientAuth } from '../_lib/auth.js';
import { getSupabaseConfig, supabaseRestRequest, verifySupabaseUser } from '../_lib/supabase.js';

export default async function handler(req, res) {
  if (!verifyClientAuth(req, res)) return;

  const cfg = getSupabaseConfig();
  if (!cfg.configured) {
    return res.status(503).json({
      ok: false,
      configured: false,
      error: 'Pro waitlist is awaiting Supabase backend configuration. No signup was recorded.',
    });
  }

  const auth = await verifySupabaseUser(req);
  if (!auth.ok) {
    return res.status(auth.status).json({
      ok: false,
      configured: true,
      error: auth.error,
    });
  }

  const user = auth.user;

  if (req.method === 'GET') {
    const queryRes = await supabaseRestRequest(
      `/rest/v1/pro_waitlist?user_id=eq.${encodeURIComponent(user.id)}&select=status,created_at,email`,
      { userToken: auth.token },
    );
    if (!queryRes.ok) {
      return res.status(queryRes.status).json({ ok: false, error: queryRes.error });
    }
    const row = Array.isArray(queryRes.data) && queryRes.data.length > 0 ? queryRes.data[0] : null;
    return res.status(200).json({
      ok: true,
      configured: true,
      joined: Boolean(row),
      status: row?.status || null,
      joinedAt: row?.created_at || null,
    });
  }

  if (req.method === 'POST') {
    const existingRes = await supabaseRestRequest(
      `/rest/v1/pro_waitlist?user_id=eq.${encodeURIComponent(user.id)}&select=status,created_at`,
      { userToken: auth.token },
    );
    if (existingRes.ok && Array.isArray(existingRes.data) && existingRes.data.length > 0) {
      const row = existingRes.data[0];
      return res.status(200).json({
        ok: true,
        joined: true,
        duplicate: true,
        status: row.status,
        joinedAt: row.created_at,
        message: "You're already on the Mimore Pro Early Access waitlist.",
      });
    }

    const displayName = String(
      req.body?.displayName ||
      user.user_metadata?.full_name ||
      user.user_metadata?.name ||
      '',
    ).trim().slice(0, 80);

    const email = String(user.email || '').trim();
    if (!email) {
      return res.status(400).json({ ok: false, error: 'Your account needs an email address to join the waitlist.' });
    }

    const insertRes = await supabaseRestRequest('/rest/v1/pro_waitlist', {
      method: 'POST',
      userToken: auth.token,
      prefer: 'return=representation',
      body: {
        user_id: user.id,
        email,
        display_name: displayName,
        status: 'waitlisted',
        source: 'android_app',
      },
    });

    if (!insertRes.ok) {
      // Handle unique race gracefully as duplicate confirmed signup.
      if (insertRes.status === 409) {
        return res.status(200).json({
          ok: true,
          joined: true,
          duplicate: true,
          status: 'waitlisted',
          message: "You're already on the Mimore Pro Early Access waitlist.",
        });
      }
      return res.status(insertRes.status).json({
        ok: false,
        error: insertRes.error || 'Unable to save waitlist signup.',
      });
    }

    const created = Array.isArray(insertRes.data) ? insertRes.data[0] : insertRes.data;
    return res.status(201).json({
      ok: true,
      joined: true,
      duplicate: false,
      status: created?.status || 'waitlisted',
      joinedAt: created?.created_at || new Date().toISOString(),
      message: "You're on the Mimore Pro Early Access waitlist.",
    });
  }

  return res.status(405).json({ error: 'Method not allowed' });
}
