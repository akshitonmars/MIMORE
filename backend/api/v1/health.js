import { verifyClientAuth } from './_lib/auth.js';
import { defaultHealthRegistry, getProviderConfigs } from './_lib/providerRouter.js';
import { getSupabaseConfig } from './_lib/supabase.js';

export default async function handler(req, res) {
  if (req.method !== 'GET') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const configs = getProviderConfigs();
  const supabaseCfg = getSupabaseConfig();
  const healthSnapshot = defaultHealthRegistry.snapshot(configs);
  const elevenReady = Boolean(String(process.env.ELEVENLABS_API_KEY || '').trim());
  const cartesiaReady = Boolean(String(process.env.CARTESIA_API_KEY || '').trim());
  const openAiReady = Boolean(String(process.env.OPENAI_API_KEY || '').trim());
  const sarvamReady = Boolean(String(process.env.SARVAM_API_KEY || '').trim());

  const voiceSttReady = Boolean(configs.groq.apiKey || configs.gemini.apiKey);
  const voiceLiveReady = Boolean(configs.gemini.apiKey || openAiReady);
  const voiceTtsCloudReady = Boolean(
    configs.gemini.apiKey ||
    elevenReady ||
    cartesiaReady ||
    openAiReady ||
    sarvamReady,
  );
  const voiceProviderPrimary = configs.gemini.apiKey
    ? 'gemini_live'
    : openAiReady
      ? 'openai_realtime'
      : elevenReady
        ? 'elevenlabs'
        : cartesiaReady
          ? 'cartesia'
          : sarvamReady
            ? 'sarvam'
            : 'device_tts';

  return res.status(200).json({
    ok: true,
    version: '2.1.0',
    supabase_auth_ready: supabaseCfg.configured,
    supabase_admin_ready: supabaseCfg.adminConfigured,
    google_auth_ready: supabaseCfg.googleAuthConfigured,
    waitlist_ready: supabaseCfg.configured,
    voice_stt_ready: voiceSttReady,
    voice_live_ready: voiceLiveReady,
    voice_tts_cloud_ready: voiceTtsCloudReady,
    voice_provider_primary: voiceProviderPrimary,
    voice_providers: {
      gemini_live: Boolean(configs.gemini.apiKey),
      gemini_tts: Boolean(configs.gemini.apiKey),
      openai_realtime: openAiReady,
      elevenlabs: elevenReady,
      cartesia: cartesiaReady,
      sarvam: sarvamReady,
    },
    providers: {
      gemini: Boolean(configs.gemini.apiKey),
      groq: Boolean(configs.groq.apiKey),
      cloudflare: Boolean(configs.cloudflare.apiKey),
      nvidia: Boolean(configs.nvidia.apiKey),
      openrouter: Boolean(configs.openrouter.apiKey),
    },
    health: healthSnapshot,
  });
}
