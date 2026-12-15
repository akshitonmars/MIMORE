import { defaultHealthRegistry, getProviderConfigs } from './_lib/providerRouter.js';

export default async function handler(req, res) {
  if (req.method !== 'GET') {
    return res.status(405).json({ error: 'Method not allowed' });
  }

  const expectedToken = (process.env.MIMORE_CLIENT_TOKEN || '').trim();
  if (expectedToken) {
    const provided = String(req.headers['x-mimore-client-token'] || '').trim();
    if (provided !== expectedToken) {
      return res.status(401).json({ error: 'Invalid client token' });
    }
  }

  const configs = getProviderConfigs();
  const healthSnapshot = defaultHealthRegistry.snapshot(configs);

  return res.status(200).json({
    ok: true,
    version: '1.1.0',
    providers: {
      gemini: Boolean(configs.gemini.apiKey),
      groq: Boolean(configs.groq.apiKey),
      nvidia: Boolean(configs.nvidia.apiKey),
      openrouter: Boolean(configs.openrouter.apiKey),
    },
    health: healthSnapshot,
  });
}
