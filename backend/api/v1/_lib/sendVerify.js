import admin from 'firebase-admin';

function initFirebaseAdmin() {
  if (admin.apps.length) return;
  const raw = process.env.FIREBASE_SERVICE_ACCOUNT;
  if (!raw || !raw.trim()) {
    throw new Error('Missing FIREBASE_SERVICE_ACCOUNT environment variable');
  }
  const serviceAccount = JSON.parse(raw);
  admin.initializeApp({
    credential: admin.credential.cert(serviceAccount),
  });
}

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function resolveBaseUrl(req) {
  const configured = String(process.env.APP_URL || '').trim().replace(/\/+$/, '');
  if (configured) return configured;
  const host = String(req?.headers?.host || '').trim();
  if (host) return `https://${host}`;
  return 'https://backend-xi-three-47.vercel.app';
}

function buildEmailHtml(displayName, verifyLink, baseUrl) {
  const safeName = escapeHtml(displayName || 'there');
  const safeLink = escapeHtml(verifyLink);
  const safeBaseUrl = escapeHtml(baseUrl);
  return `<!DOCTYPE html>
<html>
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <meta name="color-scheme" content="light dark" />
  <meta name="supported-color-schemes" content="light dark" />
</head>
<body style="margin:0; padding:0; background-color:#ffffff; font-family:-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif;">
  <table width="100%" cellpadding="0" cellspacing="0" border="0" style="background-color:#ffffff; padding:48px 16px;">
    <tr>
      <td align="center">
        <table width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:460px;">
          <!-- Brand Header with Logo -->
          <tr>
            <td align="center" style="padding-bottom:36px;">
              <table cellpadding="0" cellspacing="0" border="0" style="margin:0 auto;">
                <tr>
                  <td style="vertical-align:middle; padding-right:8px;">
                    <img src="${safeBaseUrl}/mimore-logo.png"
                         width="26"
                         height="26"
                         alt="Mimore"
                         style="display:block; border-radius:6px;" />
                  </td>
                  <td style="vertical-align:middle;">
                    <span style="font-size:20px; font-weight:700; color:#050505; letter-spacing:-0.4px;">Mimore</span>
                  </td>
                </tr>
              </table>
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:24px;">
              <img src="https://em-content.zobj.net/source/animated-noto-color-emoji/356/waving-hand_1f44b.gif" width="76" height="76" alt="Welcome" style="display:block;" />
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:10px;">
              <h1 style="margin:0; font-size:24px; font-weight:700; color:#050505; letter-spacing:-0.5px;">
                Verify your Mimore account
              </h1>
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:28px;">
              <p style="margin:0; font-size:15px; line-height:1.5; color:#555555;">
                Hey ${safeName}, click the button below to confirm your email address and activate your assistant.
              </p>
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:20px;">
              <a href="${safeLink}"
                 style="display:inline-block; background-color:#ffffff; color:#050505; border:1px solid #d4d4d4; text-decoration:none; font-size:15px; font-weight:600; padding:13px 32px; border-radius:10px;">
                Verify email
              </a>
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:32px;">
              <p style="margin:0; font-size:11.5px; line-height:1.5; color:#888888; word-break:break-all;">
                If the button doesn’t work, copy and open this link:<br />
                <a href="${safeLink}" style="color:#666666; text-decoration:underline;">${safeLink}</a>
              </p>
            </td>
          </tr>
          <tr>
            <td align="center" style="border-top:1px solid #eeeeee; padding-top:20px;">
              <p style="margin:0; font-size:12px; line-height:1.5; color:#888888;">
                If you didn’t create a Mimore account, you can safely ignore this email.
              </p>
            </td>
          </tr>
        </table>
      </td>
    </tr>
  </table>
</body>
</html>`;
}

export async function handleSendVerify(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }

  let body = req.body;
  if (typeof body === 'string') {
    try {
      body = JSON.parse(body);
    } catch {
      return res.status(400).json({ error: 'Invalid JSON body' });
    }
  }

  const { email, displayName } = body || {};
  if (!email || typeof email !== 'string' || !email.trim()) {
    return res.status(400).json({ error: 'Email is required' });
  }

  const brevoApiKey = process.env.BREVO_API_KEY;
  const senderEmail = process.env.SENDER_EMAIL;
  if (!brevoApiKey) {
    return res.status(500).json({ error: 'Missing BREVO_API_KEY environment variable' });
  }
  if (!senderEmail) {
    return res.status(500).json({ error: 'Missing SENDER_EMAIL environment variable' });
  }

  try {
    initFirebaseAdmin();

    const cleanEmail = email.trim();
    const cleanName = typeof displayName === 'string' && displayName.trim() ? displayName.trim() : 'there';

    const baseUrl = resolveBaseUrl(req);
    const rawVerifyLink = await admin.auth().generateEmailVerificationLink(cleanEmail, {
      url: `${baseUrl}/auth/action`,
      handleCodeInApp: false,
    });
    // Rewrite Firebase's default /__/auth/action link directly to our custom branded page
    // so it works even if Firebase Console's "Customize action URL" setting cannot be saved.
    const parsedLink = new URL(rawVerifyLink);
    const verifyLink = `${baseUrl}/auth/action${parsedLink.search}`;

    const brevoRes = await fetch('https://api.brevo.com/v3/smtp/email', {
      method: 'POST',
      headers: {
        accept: 'application/json',
        'api-key': brevoApiKey,
        'content-type': 'application/json',
      },
      body: JSON.stringify({
        sender: { name: 'Mimore', email: senderEmail },
        to: [{ email: cleanEmail, name: cleanName }],
        subject: 'Verify your email for Mimore',
        htmlContent: buildEmailHtml(cleanName, verifyLink, baseUrl),
      }),
    });

    if (!brevoRes.ok) {
      const errText = await brevoRes.text();
      console.error('[send-verify] Brevo error:', brevoRes.status, errText);
      return res.status(500).json({ error: 'Brevo error', status: brevoRes.status, details: errText });
    }

    return res.status(200).json({ ok: true });
  } catch (err) {
    console.error('[send-verify] Error:', err);
    return res.status(500).json({ error: err?.message || 'Internal server error' });
  }
}
