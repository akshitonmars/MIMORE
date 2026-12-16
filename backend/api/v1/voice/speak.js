import { verifyClientAuth } from '../_lib/auth.js';
import { synthesizeCloudSpeech } from '../_lib/voiceService.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const { text, voice_persona, voice_profile, speech_rate } = req.body || {};
  if (voice_persona === 'quiet_mode') {
    return res.status(204).end();
  }

  const outcome = await synthesizeCloudSpeech({
    text,
    voiceProfile: voice_profile || 'calm_female',
    speechRate: speech_rate || 1.0,
  });

  if (!outcome.ok) {
    return res.status(outcome.statusCode).json({ error: outcome.error });
  }

  res.setHeader('Content-Type', outcome.contentType);
  res.setHeader('Content-Length', outcome.audioBuffer.length);
  return res.status(200).send(outcome.audioBuffer);
}
