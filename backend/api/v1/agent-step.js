import { executeWithOrchestration } from './_lib/providerRouter.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }

  const expectedToken = (process.env.MIMORE_CLIENT_TOKEN || '').trim();
  if (expectedToken) {
    const provided = String(req.headers['x-mimore-client-token'] || '').trim();
    if (provided !== expectedToken) {
      return res.status(401).json({ error: 'Invalid client token' });
    }
  }

  const payload = req.body || {};
  if (!payload.goal || !payload.prunedScreenText) {
    return res.status(400).json({ error: 'Missing required fields: goal and prunedScreenText' });
  }

  const outcome = await executeWithOrchestration(payload);
  if (outcome.ok) {
    return res.status(outcome.statusCode).json(outcome.body);
  }
  return res.status(outcome.statusCode).json({
    error: outcome.error,
    attempts: outcome.attempts,
  });
}
