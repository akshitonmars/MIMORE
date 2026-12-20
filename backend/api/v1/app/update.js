import { buildUpdateManifest } from '../_lib/updateManifest.js';

export default function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store, max-age=0');
  res.setHeader('X-Content-Type-Options', 'nosniff');

  if (req.method !== 'GET') {
    res.setHeader('Allow', 'GET');
    return res.status(405).json({ error: 'Method not allowed' });
  }

  // This endpoint is intentionally public: it must work before a user signs in.
  const result = buildUpdateManifest({ query: req.query || {} });
  return res.status(result.status).json(result.body);
}
