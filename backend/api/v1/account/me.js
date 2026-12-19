import { verifyClientAuth } from '../_lib/auth.js';
import {
  deleteSupabaseAuthUser,
  getSupabaseConfig,
  supabaseRestRequest,
  verifySupabaseUser,
} from '../_lib/supabase.js';

export default async function handler(req, res) {
  if (!verifyClientAuth(req, res)) return;

  const cfg = getSupabaseConfig();
  if (!cfg.configured) {
    return res.status(503).json({
      ok: false,
      configured: false,
      error: 'Supabase authentication is not configured on the backend yet.',
    });
  }

  const auth = await verifySupabaseUser(req);
  if (!auth.ok) {
    return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });
  }

  const user = auth.user;
  const userId = user.id;

  if (req.method === 'GET') {
    const profileRes = await supabaseRestRequest(
      `/rest/v1/profiles?id=eq.${encodeURIComponent(userId)}&select=*`,
      { userToken: auth.token },
    );
    const profile = Array.isArray(profileRes.data) && profileRes.data.length > 0 ? profileRes.data[0] : null;
    return res.status(200).json({
      ok: true,
      configured: true,
      user: {
        id: user.id,
        email: user.email || '',
        createdAt: user.created_at || null,
        authProvider: user.app_metadata?.provider || 'email',
      },
      profile: profile || {
        id: user.id,
        email: user.email || '',
        display_name: user.user_metadata?.full_name || user.user_metadata?.name || '',
        username: null,
        avatar_url: user.user_metadata?.avatar_url || user.user_metadata?.picture || null,
        plan: 'free',
        timezone: 'UTC',
        theme_preference: 'warm_dark',
        notifications_enabled: true,
        onboarding_completed: false,
        created_at: user.created_at || null,
      },
    });
  }

  if (req.method === 'PATCH') {
    const body = req.body || {};
    const updates = {};
    if (typeof body.displayName === 'string') updates.display_name = body.displayName.trim().slice(0, 80);
    if (typeof body.username === 'string') {
      const cleaned = body.username.trim().toLowerCase().replace(/[^a-z0-9._-]/g, '').slice(0, 32);
      updates.username = cleaned || null;
    }
    if (typeof body.avatarUrl === 'string') updates.avatar_url = body.avatarUrl.trim() || null;
    if (typeof body.timezone === 'string') updates.timezone = body.timezone.trim().slice(0, 64) || 'UTC';
    if (typeof body.themePreference === 'string' && ['system', 'warm_dark', 'warm_light'].includes(body.themePreference)) {
      updates.theme_preference = body.themePreference;
    }
    if (typeof body.notificationsEnabled === 'boolean') updates.notifications_enabled = body.notificationsEnabled;
    if (typeof body.onboardingCompleted === 'boolean') updates.onboarding_completed = body.onboardingCompleted;

    const patchRes = await supabaseRestRequest(
      `/rest/v1/profiles?id=eq.${encodeURIComponent(userId)}`,
      {
        method: 'PATCH',
        body: updates,
        userToken: auth.token,
        prefer: 'return=representation',
      },
    );
    if (!patchRes.ok) {
      const isConflict = patchRes.status === 409 || String(patchRes.error || '').toLowerCase().includes('unique');
      return res.status(isConflict ? 409 : patchRes.status).json({
        ok: false,
        error: isConflict ? 'That username is already taken.' : patchRes.error,
      });
    }
    const updated = Array.isArray(patchRes.data) ? patchRes.data[0] : patchRes.data;
    return res.status(200).json({ ok: true, profile: updated });
  }

  if (req.method === 'DELETE') {
    const delRes = await deleteSupabaseAuthUser(userId);
    if (!delRes.ok) {
      return res.status(delRes.status).json({ ok: false, error: delRes.error });
    }
    return res.status(200).json({ ok: true, deleted: true });
  }

  return res.status(405).json({ error: 'Method not allowed' });
}
