export function verifyClientAuth(req, res, env = process.env) {
  const expectedToken = String(env.MIMORE_CLIENT_TOKEN || env.MIMORE_CLIENT_KEY || '').trim();
  if (!expectedToken) return true;

  const provided = String(
    req.headers['x-mimore-client-key'] || req.headers['x-mimore-client-token'] || '',
  ).trim();

  if (provided !== expectedToken) {
    res.status(401).json({ error: 'Invalid client token' });
    return false;
  }
  return true;
}

export async function readRawRequestBody(req) {
  const chunks = [];
  for await (const chunk of req) {
    chunks.push(typeof chunk === 'string' ? Buffer.from(chunk) : chunk);
  }
  return Buffer.concat(chunks);
}
