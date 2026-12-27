import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';
import { handleSendVerify } from '../_lib/sendVerify.js';
import { sanitizeAvatarUrl } from '../_lib/usagePolicy.js';

function profileFallback(user) {
  return {
    id: user.id,
    firebase_uid: user.firebaseUid || null,
    email: user.email || '',
    display_name: user.user_metadata?.full_name || user.user_metadata?.name || '',
    username: null,
    avatar_url: sanitizeAvatarUrl(user.user_metadata?.avatar_url || user.user_metadata?.picture),
    plan: 'free',
    timezone: 'UTC',
    theme_preference: 'warm_dark',
    notifications_enabled: true,
    onboarding_completed: false,
    created_at: user.created_at || null,
    auth_provider: 'firebase',
  };
}

function normalizeProfileRow(row, user) {
  if (!row) return profileFallback(user);
  return {
    ...row,
    firebase_uid: row.firebase_uid || user.firebaseUid || null,
    avatar_url: sanitizeAvatarUrl(row.avatar_url),
    display_name: typeof row.display_name === 'string' ? row.display_name.trim() : '',
  };
}

export default async function handler(req, res) {
  if (req.query?._route === 'send-verify' || String(req.url || '').startsWith('/api/send-verify')) {
    return handleSendVerify(req, res);
  }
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
    const tokenName = String(user.user_metadata?.full_name || user.user_metadata?.name || '').trim().slice(0, 80);
    const tokenAvatar = sanitizeAvatarUrl(user.user_metadata?.avatar_url || user.user_metadata?.picture);
    const [profile] = await sql`
      INSERT INTO public.profiles (id, email, display_name, avatar_url, auth_provider)
      VALUES (
        ${user.id}::uuid,
        ${user.email || null},
        ${tokenName},
        ${tokenAvatar},
        'firebase'
      )
      ON CONFLICT (id) DO UPDATE
      SET email = COALESCE(NULLIF(EXCLUDED.email, ''), public.profiles.email),
          display_name = CASE
            WHEN COALESCE(NULLIF(trim(public.profiles.display_name), ''), '') = '' AND EXCLUDED.display_name <> ''
            THEN EXCLUDED.display_name
            ELSE public.profiles.display_name
          END,
          avatar_url = CASE
            WHEN COALESCE(NULLIF(trim(public.profiles.avatar_url), ''), '') = '' AND EXCLUDED.avatar_url IS NOT NULL
            THEN EXCLUDED.avatar_url
            ELSE public.profiles.avatar_url
          END
      RETURNING *
    `;

    // Best-effort sync of firebase_uid column once migration 002 is applied.
    if (user.firebaseUid) {
      await sql`
        UPDATE public.profiles
        SET firebase_uid = ${user.firebaseUid}
        WHERE id = ${user.id}::uuid AND (firebase_uid IS NULL OR firebase_uid = '')
      `.catch(() => {});
    }

    if (req.method === 'GET') {
      return res.status(200).json({
        ok: true,
        configured: true,
        user: {
          id: user.id,
          firebaseUid: user.firebaseUid || '',
          email: user.email || '',
          displayName: tokenName,
          avatarUrl: tokenAvatar,
          createdAt: user.created_at || null,
          authProvider: 'firebase',
        },
        profile: normalizeProfileRow(profile, user),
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
      const sanitizedAvatar = hasAvatar ? sanitizeAvatarUrl(body.avatarUrl) : null;
      const [updated] = await sql`
        UPDATE public.profiles SET
          display_name = CASE WHEN ${hasDisplayName} THEN ${hasDisplayName ? body.displayName.trim().slice(0, 80) : ''} ELSE display_name END,
          username = CASE WHEN ${hasUsername} THEN ${username} ELSE username END,
          avatar_url = CASE WHEN ${hasAvatar} THEN ${sanitizedAvatar} ELSE avatar_url END,
          timezone = CASE WHEN ${hasTimezone} THEN ${hasTimezone ? body.timezone.trim().slice(0, 64) || 'UTC' : 'UTC'} ELSE timezone END,
          theme_preference = CASE WHEN ${hasTheme} THEN ${hasTheme ? body.themePreference : 'warm_dark'} ELSE theme_preference END,
          notifications_enabled = CASE WHEN ${hasNotifications} THEN ${hasNotifications ? body.notificationsEnabled : true} ELSE notifications_enabled END,
          onboarding_completed = CASE WHEN ${hasOnboarding} THEN ${hasOnboarding ? body.onboardingCompleted : false} ELSE onboarding_completed END
        WHERE id = ${user.id}::uuid
        RETURNING *
      `;
      return res.status(200).json({ ok: true, profile: normalizeProfileRow(updated, user) });
    }

    const apiKey = String(process.env.FIREBASE_WEB_API_KEY || '').trim();
    if (!apiKey) {
      return res.status(503).json({
        ok: false,
        error: 'Account deletion is not configured. Set FIREBASE_WEB_API_KEY on the backend.',
      });
    }

    const deleteResponse = await fetch(
      `https://identitytoolkit.googleapis.com/v1/accounts:delete?key=${encodeURIComponent(apiKey)}`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ idToken: auth.token }),
      },
    );
    if (!deleteResponse.ok) {
      const body = await deleteResponse.json().catch(() => ({}));
      return res.status(502).json({
        ok: false,
        error: body.error?.message === 'USER_NOT_FOUND'
          ? 'Firebase account was already deleted.'
          : `Firebase account deletion failed (HTTP ${deleteResponse.status}).`,
      });
    }

    await sql`DELETE FROM public.user_usage WHERE user_id = ${user.id}::uuid`.catch(() => {});
    await sql`DELETE FROM public.task_usage_events WHERE user_id = ${user.id}::uuid`;
    await sql`DELETE FROM public.pro_waitlist WHERE user_id = ${user.id}::uuid`;
    await sql`DELETE FROM public.profiles WHERE id = ${user.id}::uuid`;
    return res.status(200).json({ ok: true, deleted: true });
  } catch (error) {
    const message = String(error?.message || 'Database operation failed');
    const conflict = /unique|duplicate key/i.test(message);
    return res.status(conflict ? 409 : 500).json({
      ok: false,
      error: conflict ? 'That username is already taken.' : 'Account service is temporarily unavailable.',
    });
  }
}
