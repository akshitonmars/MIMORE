import { verifyClientAuth } from '../_lib/auth.js';
import { createLiveVoiceSession } from '../_lib/voiceService.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const {
    voice_profile,
    voice_persona,
    language_style,
    voice_provider,
    is_device_locked,
    library_hints,
    conversation_history,
  } = req.body || {};

  const outcome = await createLiveVoiceSession({
    voiceProfile: voice_profile || 'calm_female',
    voicePersona: voice_persona || 'warm_friend',
    languageStyle: language_style || 'english',
    voiceProvider: voice_provider || 'auto',
    isDeviceLocked: Boolean(is_device_locked),
    libraryHints: Array.isArray(library_hints) ? library_hints : [],
    conversationHistory: Array.isArray(conversation_history) ? conversation_history : [],
  });

  if (!outcome.ok) {
    return res.status(outcome.statusCode).json({ error: outcome.error });
  }
  return res.status(200).json(outcome.body);
}
