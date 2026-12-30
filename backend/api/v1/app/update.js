import { buildUpdateManifest, fetchLatestAppVersion } from '../_lib/updateManifest.js';

export default async function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store, max-age=0');
  res.setHeader('X-Content-Type-Options', 'nosniff');

  if (req.method !== 'GET') {
    res.setHeader('Allow', 'GET');
    return res.status(405).json({ error: 'Method not allowed' });
  }

  // Public unauthenticated dynamic GitHub Releases version gate (GET /app/version)
  if (String(req.query?._route || '').trim().toLowerCase() === 'version') {
    const versionRes = await fetchLatestAppVersion();
    return res.status(versionRes.status).json(versionRes.body);
  }

  // Legacy update manifest endpoint (intentionally public: works before sign-in).
  const result = buildUpdateManifest({ query: req.query || {} });
  return res.status(result.status).json(result.body);
}
