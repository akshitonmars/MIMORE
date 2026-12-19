import { verifyClientAuth } from '../_lib/auth.js';
import { getNeonSql, verifyNeonUser } from '../_lib/neon.js';

export default async function handler(req, res) {
  if (!['GET', 'POST'].includes(req.method)) return res.status(405).json({ error: 'Method not allowed' });
  if (!verifyClientAuth(req, res)) return;

  const auth = await verifyNeonUser(req);
  if (!auth.ok) return res.status(auth.status).json({ ok: false, configured: auth.configured, error: auth.error });

  const user = auth.user;
  try {
    const sql = getNeonSql();
    if (req.method === 'GET') {
      const [row] = await sql`
        SELECT status, created_at, email
        FROM public.pro_waitlist
        WHERE user_id = ${user.id}::uuid
        LIMIT 1
      `;
      return res.status(200).json({
        ok: true,
        configured: true,
        joined: Boolean(row),
        status: row?.status || null,
        joinedAt: row?.created_at || null,
      });
    }

    const email = String(user.email || '').trim();
    if (!email) return res.status(400).json({ ok: false, error: 'Your account needs an email address to join the waitlist.' });

    const displayName = String(
      req.body?.displayName || user.user_metadata?.full_name || user.user_metadata?.name || '',
    ).trim().slice(0, 80);

    const [row] = await sql`
      INSERT INTO public.pro_waitlist (user_id, email, display_name, status, source)
      VALUES (${user.id}::uuid, ${email}, ${displayName}, 'waitlisted', 'android_app')
      ON CONFLICT (user_id) DO NOTHING
      RETURNING status, created_at
    `;

    if (!row) {
      const [existing] = await sql`
        SELECT status, created_at FROM public.pro_waitlist
        WHERE user_id = ${user.id}::uuid LIMIT 1
      `;
      return res.status(200).json({
        ok: true,
        joined: Boolean(existing),
        duplicate: true,
        status: existing?.status || 'waitlisted',
        joinedAt: existing?.created_at || null,
        message: "You're already on the Mimore Pro Early Access waitlist.",
      });
    }

    return res.status(201).json({
      ok: true,
      joined: true,
      duplicate: false,
      status: row.status,
      joinedAt: row.created_at,
      message: "You're on the Mimore Pro Early Access waitlist.",
    });
  } catch {
    return res.status(503).json({ ok: false, error: 'Neon Pro waitlist service is unavailable.' });
  }
}
