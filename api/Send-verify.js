import admin from "firebase-admin";

if (!admin.apps.length) {
  admin.initializeApp({
    credential: admin.credential.cert(JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT)),
  });
}

function buildEmailHtml(displayName, verifyLink) {
  return `<!DOCTYPE html>
<html>
<body style="margin:0; padding:0; background-color:#ffffff; font-family:-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif;">
  <table width="100%" cellpadding="0" cellspacing="0" border="0" style="background-color:#ffffff; padding:48px 16px;">
    <tr>
      <td align="center">
        <table width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:460px;">
          <tr>
            <td align="center" style="padding-bottom:36px;">
              <span style="font-size:20px; font-weight:700; color:#050505; letter-spacing:-0.4px;">Mimore</span>
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:24px;">
              <!-- Replace with your hosted waving-hand.gif URL -->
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
                Hey ${displayName}, click the button below to confirm your email address and activate your assistant.
              </p>
            </td>
          </tr>
          <tr>
            <td align="center" style="padding-bottom:36px;">
              <a href="${verifyLink}"
                 style="display:inline-block; background-color:#0a0a0a; color:#ffffff; text-decoration:none; font-size:15px; font-weight:600; padding:13px 32px; border-radius:10px;">
                Verify email
              </a>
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

export default async function handler(req, res) {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }

  const { email, displayName } = req.body || {};
  if (!email) {
    return res.status(400).json({ error: "Email is required" });
  }

  try {
    // 1. Generate Firebase's secure verification link
    const verifyLink = await admin.auth().generateEmailVerificationLink(email, {
      url: "https://mimore-47ec3.firebaseapp.com", // We'll swap this to your custom /auth/action page next
      handleCodeInApp: false,
    });

    // 2. Send via Brevo Transactional API
    const brevoRes = await fetch("https://api.brevo.com/v3/smtp/email", {
      method: "POST",
      headers: {
        accept: "application/json",
        "api-key": process.env.BREVO_API_KEY,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        sender: { name: "Mimore", email: process.env.SENDER_EMAIL },
        to: [{ email, name: displayName || "User" }],
        subject: "Verify your email for Mimore",
        htmlContent: buildEmailHtml(displayName || "there", verifyLink),
      }),
    });

    if (!brevoRes.ok) {
      const errText = await brevoRes.text();
      return res.status(500).json({ error: "Brevo error", details: errText });
    }

    return res.status(200).json({ ok: true });
  } catch (err) {
    return res.status(500).json({ error: err.message });
  }
}
