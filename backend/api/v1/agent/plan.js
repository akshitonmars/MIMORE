import { verifyClientAuth } from '../_lib/auth.js';
import { planIntentAndTier } from '../_lib/providerRouter.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const payload = req.body || {};
  if (!payload.goal) {
    return res.status(400).json({ error: 'Missing required field: goal' });
  }

  const outcome = await planIntentAndTier(payload);
  if (outcome.ok) {
    return res.status(outcome.statusCode).json(outcome.body);
  }
  return res.status(outcome.statusCode).json({
    error: outcome.error,
    attempts: outcome.attempts,
  });
}
