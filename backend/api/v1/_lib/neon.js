import { createRemoteJWKSet, jwtVerify } from 'jose';
import { neon } from '@neondatabase/serverless';

let sqlClient;
let jwksClient;

export function getNeonConfig(env = process.env) {
  const databaseUrl = String(env.NEON_DATABASE_URL || env.DATABASE_URL || '').trim();
  const authUrl = String(env.NEON_AUTH_URL || '').trim().replace(/\/+$/, '');
  const jwksUrl = String(env.NEON_AUTH_JWKS_URL || '').trim();
  return {
    databaseUrl,
    authUrl,
    jwksUrl: jwksUrl || (authUrl ? `${authUrl}/.well-known/jwks.json` : ''),
    configured: Boolean(databaseUrl && authUrl && (jwksUrl || authUrl)),
  };
}

export function extractBearerToken(req) {
  const header = String(req?.headers?.authorization || req?.headers?.Authorization || '').trim();
  return header.toLowerCase().startsWith('bearer ') ? header.slice(7).trim() : '';
}

export function getNeonSql(env = process.env) {
  const cfg = getNeonConfig(env);
  if (!cfg.databaseUrl) throw new Error('NEON_DATABASE_URL is not configured.');
  if (!sqlClient) sqlClient = neon(cfg.databaseUrl);
  return sqlClient;
}

export async function verifyNeonUser(req, env = process.env) {
  const cfg = getNeonConfig(env);
  if (!cfg.configured) {
    return { ok: false, configured: false, status: 503, error: 'Neon Auth and database are not configured.' };
  }
  const token = extractBearerToken(req);
  if (!token) {
    return { ok: false, configured: true, status: 401, error: 'Missing Authorization Bearer token.' };
  }

  try {
    if (!jwksClient) jwksClient = createRemoteJWKSet(new URL(cfg.jwksUrl));
    const { payload } = await jwtVerify(token, jwksClient, { clockTolerance: 5 });
    if (typeof payload.sub !== 'string' || !payload.sub) {
      return { ok: false, configured: true, status: 401, error: 'Session token has no user identity.' };
    }
    return {
      ok: true,
      configured: true,
      token,
      user: {
        id: payload.sub,
        email: typeof payload.email === 'string' ? payload.email : '',
        created_at: payload.iat ? new Date(Number(payload.iat) * 1000).toISOString() : null,
        user_metadata: {
          name: typeof payload.name === 'string' ? payload.name : '',
          full_name: typeof payload.name === 'string' ? payload.name : '',
          picture: typeof payload.picture === 'string' ? payload.picture : '',
          avatar_url: typeof payload.picture === 'string' ? payload.picture : '',
        },
        app_metadata: { provider: 'neon_auth' },
      },
    };
  } catch {
    return { ok: false, configured: true, status: 401, error: 'Invalid or expired Neon Auth session token.' };
  }
}

export function neonConfigError() {
  const cfg = getNeonConfig();
  if (!cfg.configured) return 'Set NEON_DATABASE_URL, NEON_AUTH_URL and NEON_AUTH_JWKS_URL on the backend.';
  return '';
}
