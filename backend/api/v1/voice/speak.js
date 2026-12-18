import { verifyClientAuth } from '../_lib/auth.js';
import { synthesizeCloudSpeech, synthesizeCloudSpeechStream } from '../_lib/voiceService.js';

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const {
    text,
    voice_persona,
    voice_profile,
    speech_rate,
    language_style,
    voice_provider,
    stream,
  } = req.body || {};

  if (voice_persona === 'quiet_mode') {
    return res.status(204).end();
  }

  const wantsStream = Boolean(stream) || req.query?.stream === '1';
  if (wantsStream) {
    let headersSent = false;
    const outcome = await synthesizeCloudSpeechStream({
      text,
      voiceProfile: voice_profile || 'calm_female',
      voicePersona: voice_persona || 'warm_friend',
      speechRate: speech_rate || 1.0,
      languageStyle: language_style || 'english',
      voiceProvider: voice_provider || 'auto',
      onMeta: ({ provider, sampleRate }) => {
        if (!headersSent) {
          headersSent = true;
          res.statusCode = 200;
          res.setHeader('Content-Type', `audio/L16;rate=${sampleRate || 24000}`);
          res.setHeader('X-Mimore-Voice-Provider', provider || 'cloud_tts');
          res.setHeader('Cache-Control', 'no-store');
        }
      },
      onPcmChunk: (buf) => {
        if (!headersSent) {
          headersSent = true;
          res.statusCode = 200;
          res.setHeader('Content-Type', 'audio/L16;rate=24000');
          res.setHeader('Cache-Control', 'no-store');
        }
        res.write(buf);
      },
    });

    if (headersSent) {
      return res.end();
    }
    if (!outcome.ok) {
      return res.status(outcome.statusCode || 501).json({ error: outcome.error });
    }
    if (outcome.audioBuffer) {
      res.setHeader('Content-Type', outcome.contentType || 'audio/mpeg');
      res.setHeader('Content-Length', outcome.audioBuffer.length);
      return res.status(200).send(outcome.audioBuffer);
    }
    return res.end();
  }

  const outcome = await synthesizeCloudSpeech({
    text,
    voiceProfile: voice_profile || 'calm_female',
    voicePersona: voice_persona || 'warm_friend',
    speechRate: speech_rate || 1.0,
    languageStyle: language_style || 'english',
    voiceProvider: voice_provider || 'auto',
  });

  if (!outcome.ok) {
    return res.status(outcome.statusCode).json({ error: outcome.error });
  }

  res.setHeader('Content-Type', outcome.contentType);
  res.setHeader('Content-Length', outcome.audioBuffer.length);
  if (outcome.provider) {
    res.setHeader('X-Mimore-Voice-Provider', outcome.provider);
  }
  return res.status(200).send(outcome.audioBuffer);
}
