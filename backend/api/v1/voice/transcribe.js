import { readRawRequestBody, verifyClientAuth } from '../_lib/auth.js';
import { parseMultipartFormData } from '../_lib/multipart.js';
import { transcribeVoiceAudio } from '../_lib/voiceService.js';

export const config = {
  api: {
    bodyParser: false,
  },
};

export default async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Method not allowed' });
  }
  if (!verifyClientAuth(req, res)) return;

  const contentType = String(req.headers['content-type'] || '').toLowerCase();
  const rawBuffer = await readRawRequestBody(req);

  let audioBuffer = null;
  let filename = 'command.wav';
  let mimeType = 'audio/wav';
  let languageHint = String(req.headers['x-language-hint'] || 'auto').trim().toLowerCase();

  if (contentType.includes('multipart/form-data')) {
    try {
      const parsed = parseMultipartFormData(rawBuffer, req.headers['content-type']);
      const filePart = parsed.files.audio || parsed.files.file || Object.values(parsed.files)[0];
      if (!filePart || !filePart.data?.length) {
        return res.status(400).json({ error: 'Missing multipart audio file' });
      }
      audioBuffer = filePart.data;
      filename = filePart.filename || filename;
      mimeType = filePart.mimeType || mimeType;
      if (parsed.fields.language_hint) {
        languageHint = parsed.fields.language_hint.toLowerCase();
      }
    } catch (err) {
      return res.status(400).json({ error: err.message });
    }
  } else if (contentType.includes('application/json')) {
    try {
      const body = JSON.parse(rawBuffer.toString('utf8') || '{}');
      if (!body.audioBase64) {
        return res.status(400).json({ error: 'Missing audioBase64 in JSON payload' });
      }
      audioBuffer = Buffer.from(body.audioBase64, 'base64');
      mimeType = body.mimeType || mimeType;
      if (body.language_hint) languageHint = String(body.language_hint).toLowerCase();
    } catch (err) {
      return res.status(400).json({ error: `Invalid JSON: ${err.message}` });
    }
  } else if (rawBuffer.length > 0) {
    audioBuffer = rawBuffer;
    if (contentType.startsWith('audio/')) {
      mimeType = contentType.split(';')[0].trim();
    }
  }

  if (!audioBuffer || audioBuffer.length === 0) {
    return res.status(400).json({ error: 'Empty audio payload' });
  }

  const outcome = await transcribeVoiceAudio({
    audioBuffer,
    filename,
    mimeType,
    languageHint,
  });

  if (outcome.ok) {
    return res.status(200).json(outcome.body);
  }
  return res.status(outcome.statusCode).json({ error: outcome.error });
}
