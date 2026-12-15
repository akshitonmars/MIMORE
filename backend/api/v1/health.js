export default async function handler(req, res) {
  if (req.method !== 'GET') {
    return res.status(405).json({ error: 'Method not allowed' })
  }

  const expectedToken = (process.env.MIMORE_CLIENT_TOKEN || '').trim()
  if (expectedToken) {
    const provided = String(req.headers['x-mimore-client-token'] || '').trim()
    if (provided !== expectedToken) {
      return res.status(401).json({ error: 'Invalid client token' })
    }
  }

  return res.status(200).json({
    ok: true,
    version: '1.0.0',
    providers: {
      gemini: Boolean((process.env.GEMINI_API_KEY || '').trim()),
      groq: Boolean((process.env.GROQ_API_KEY || '').trim()),
      nvidia: Boolean((process.env.NVIDIA_NIM_API_KEY || '').trim()),
      openrouter: Boolean((process.env.OPENROUTER_API_KEY || '').trim()),
    },
  })
}
