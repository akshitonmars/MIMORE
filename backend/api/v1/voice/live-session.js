import { verifyClientAuth } from '../_lib/auth.js';
import { createGeminiLiveSession } from '../_lib/voiceService.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const {
    voice_profile,
    voice_persona,
    language_style,
    is_device_locked,
    library_hints,
  } = req.body || {};

  const outcome = await createGeminiLiveSession({
    voiceProfile: voice_profile || 'calm_female',
    voicePersona: voice_persona || 'warm_friend',
    languageStyle: language_style || 'english',
    isDeviceLocked: Boolean(is_device_locked),
    libraryHints: Array.isArray(library_hints) ? library_hints : [],
  });

  if (!outcome.ok) {
    return res.status(outcome.statusCode).json({ error: outcome.error });
  }
  return res.status(200).json(outcome.body);
}
