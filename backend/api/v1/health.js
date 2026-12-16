import { verifyClientAuth } from './_lib/auth.js';
import { defaultHealthRegistry, getProviderConfigs } from './_lib/providerRouter.js';

export default async function handler(req, res) {
  if (req.method !== 'GET') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const configs = getProviderConfigs();
  const healthSnapshot = defaultHealthRegistry.snapshot(configs);
  const voiceSttReady = Boolean(configs.groq.apiKey || configs.gemini.apiKey);
  const voiceTtsCloudReady = Boolean(
    String(process.env.ELEVENLABS_API_KEY || '').trim() ||
    String(process.env.CARTESIA_API_KEY || '').trim() ||
    String(process.env.OPENAI_API_KEY || '').trim(),
  );

  return res.status(200).json({
    ok: true,
    version: '1.2.0',
    voice_stt_ready: voiceSttReady,
    voice_tts_cloud_ready: voiceTtsCloudReady,
    providers: {
      gemini: Boolean(configs.gemini.apiKey),
      groq: Boolean(configs.groq.apiKey),
      nvidia: Boolean(configs.nvidia.apiKey),
      openrouter: Boolean(configs.openrouter.apiKey),
    },
    health: healthSnapshot,
  });
}
