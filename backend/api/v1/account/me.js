import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonConfig, getNeonSql, verifyNeonUser } from '../_lib/neon.js';

function profileFallback(user) {
  return {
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
  };
}

export default async function handler(req, res) {
  if (!verifyClientAuth(req, res)) return;
  if (!['GET', 'PATCH', 'DELETE'].includes(req.method)) {
    return res.status(405).json({ error: 'Method not allowed' });
  }

  const auth = await verifyNeonUser(req);
  if (!auth.ok) {
    return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });
  }

  try {
    const sql = getNeonSql();
    const user = auth.user;
    const [profile] = await sql`
      INSERT INTO public.profiles (id, email, display_name, avatar_url, auth_provider)
      VALUES (
        ${user.id}::uuid,
        ${user.email || null},
        ${user.user_metadata?.full_name || user.user_metadata?.name || ''},
        ${user.user_metadata?.avatar_url || user.user_metadata?.picture || null},
        'neon_auth'
      )
      ON CONFLICT (id) DO UPDATE
      SET email = COALESCE(EXCLUDED.email, public.profiles.email)
      RETURNING *
    `;

    if (req.method === 'GET') {
      return res.status(200).json({
        ok: true,
        configured: true,
        user: {
          id: user.id,
          email: user.email || '',
          createdAt: user.created_at || null,
          authProvider: 'neon_auth',
        },
        profile: profile || profileFallback(user),
      });
    }

    if (req.method === 'PATCH') {
      const body = req.body || {};
      const hasDisplayName = typeof body.displayName === 'string';
      const hasUsername = typeof body.username === 'string';
      const hasAvatar = typeof body.avatarUrl === 'string';
      const hasTimezone = typeof body.timezone === 'string';
      const hasTheme = ['system', 'warm_dark', 'warm_light'].includes(body.themePreference);
      const hasNotifications = typeof body.notificationsEnabled === 'boolean';
      const hasOnboarding = typeof body.onboardingCompleted === 'boolean';
      const username = hasUsername
        ? body.username.trim().toLowerCase().replace(/[^a-z0-9._-]/g, '').slice(0, 32) || null
        : null;
      const [updated] = await sql`
        UPDATE public.profiles SET
          display_name = CASE WHEN ${hasDisplayName} THEN ${hasDisplayName ? body.displayName.trim().slice(0, 80) : ''} ELSE display_name END,
          username = CASE WHEN ${hasUsername} THEN ${username} ELSE username END,
          avatar_url = CASE WHEN ${hasAvatar} THEN ${hasAvatar ? body.avatarUrl.trim() || null : null} ELSE avatar_url END,
          timezone = CASE WHEN ${hasTimezone} THEN ${hasTimezone ? body.timezone.trim().slice(0, 64) || 'UTC' : 'UTC'} ELSE timezone END,
          theme_preference = CASE WHEN ${hasTheme} THEN ${hasTheme ? body.themePreference : 'warm_dark'} ELSE theme_preference END,
          notifications_enabled = CASE WHEN ${hasNotifications} THEN ${hasNotifications ? body.notificationsEnabled : true} ELSE notifications_enabled END,
          onboarding_completed = CASE WHEN ${hasOnboarding} THEN ${hasOnboarding ? body.onboardingCompleted : false} ELSE onboarding_completed END
        WHERE id = ${user.id}::uuid
        RETURNING *
      `;
      return res.status(200).json({ ok: true, profile: updated });
    }

    const cfg = getNeonConfig();
    const apiKey = String(process.env.NEON_API_KEY || '').trim();
    const projectId = String(process.env.NEON_PROJECT_ID || '').trim();
    const branchId = String(process.env.NEON_BRANCH_ID || '').trim();
    if (!apiKey || !projectId || !branchId) {
      return res.status(503).json({
        ok: false,
        error: 'Account deletion is not configured. Set the Neon management API credentials on the backend.',
      });
    }

    const deleteUrl = `https://console.neon.tech/api/v2/projects/${encodeURIComponent(projectId)}/branches/${encodeURIComponent(branchId)}/auth/users/${encodeURIComponent(user.id)}`;
    const deleteResponse = await fetch(deleteUrl, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${apiKey}` },
    });
    if (!deleteResponse.ok && deleteResponse.status !== 404) {
      const message = await deleteResponse.text().catch(() => '');
      return res.status(502).json({
        ok: false,
        error: `Neon Auth account deletion failed (HTTP ${deleteResponse.status}). ${message.slice(0, 200)}`,
      });
    }

    await sql`DELETE FROM public.task_usage_events WHERE user_id = ${user.id}::uuid`;
    await sql`DELETE FROM public.pro_waitlist WHERE user_id = ${user.id}::uuid`;
    await sql`DELETE FROM public.profiles WHERE id = ${user.id}::uuid`;
    return res.status(200).json({ ok: true, deleted: true });
  } catch (error) {
    const message = String(error?.message || 'Database operation failed');
    const conflict = /unique|duplicate key/i.test(message);
    return res.status(conflict ? 409 : 500).json({
      ok: false,
      error: conflict ? 'That username is already taken.' : 'Neon account service is temporarily unavailable.',
    });
  }
}
