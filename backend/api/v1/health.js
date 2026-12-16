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
  const voiceLiveReady = Boolean(configs.gemini.apiKey);
  const voiceTtsCloudReady = Boolean(
    configs.gemini.apiKey ||
    String(process.env.ELEVENLABS_API_KEY || '').trim() ||
    String(process.env.CARTESIA_API_KEY || '').trim() ||
    String(process.env.OPENAI_API_KEY || '').trim(),
  );
  const voiceProviderPrimary = String(process.env.ELEVENLABS_API_KEY || '').trim()
    ? 'elevenlabs'
    : String(process.env.CARTESIA_API_KEY || '').trim()
      ? 'cartesia'
      : configs.gemini.apiKey
        ? 'gemini_live'
        : String(process.env.OPENAI_API_KEY || '').trim()
          ? 'openai'
          : 'device_tts';

  return res.status(200).json({
    ok: true,
    version: '1.3.0',
    voice_stt_ready: voiceSttReady,
    voice_live_ready: voiceLiveReady,
    voice_tts_cloud_ready: voiceTtsCloudReady,
    voice_provider_primary: voiceProviderPrimary,
    providers: {
      gemini: Boolean(configs.gemini.apiKey),
      groq: Boolean(configs.groq.apiKey),
      nvidia: Boolean(configs.nvidia.apiKey),
      openrouter: Boolean(configs.openrouter.apiKey),
    },
    health: healthSnapshot,
  });
}
