import { createHash } from 'node:crypto';
import { createRemoteJWKSet, jwtVerify } from 'jose';
import { neon } from '@neondatabase/serverless';

const FIREBASE_JWKS_URL = 'https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com';
let sqlClient;
let jwksClient;

export function getNeonConfig(env = process.env) {
  const databaseUrl = String(env.NEON_DATABASE_URL || env.DATABASE_URL || '').trim();
  const firebaseProjectId = String(env.FIREBASE_PROJECT_ID || 'mimore-47ec3').trim();
  return {
    databaseUrl,
    firebaseProjectId,
    jwksUrl: FIREBASE_JWKS_URL,
    configured: Boolean(databaseUrl && firebaseProjectId),
  };
}

export function extractBearerToken(req) {
  const header = String(req?.headers?.authorization || req?.headers?.Authorization || '').trim();
  return header.toLowerCase().startsWith('bearer ') ? header.slice(7).trim() : '';
}

// Existing Postgres tables use UUID keys. Derive a stable UUID from each Firebase UID.
export function firebaseUidToUuid(uid) {
  const hex = createHash('sha256').update(`mimore-firebase:${String(uid)}`).digest('hex').slice(0, 32).split('');
  hex[12] = '5';
  hex[16] = ['8', '9', 'a', 'b'][parseInt(hex[16], 16) % 4];
  const value = hex.join('');
  return `${value.slice(0, 8)}-${value.slice(8, 12)}-${value.slice(12, 16)}-${value.slice(16, 20)}-${value.slice(20)}`;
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
    return { ok: false, configured: false, status: 503, error: 'Firebase Authentication and Neon Postgres are not configured.' };
  }
  const token = extractBearerToken(req);
  if (!token) {
    return { ok: false, configured: true, status: 401, error: 'Missing Authorization Bearer token.' };
  }

  try {
    if (!jwksClient) jwksClient = createRemoteJWKSet(new URL(cfg.jwksUrl));
    const issuer = `https://securetoken.google.com/${cfg.firebaseProjectId}`;
    const { payload } = await jwtVerify(token, jwksClient, {
      issuer,
      audience: cfg.firebaseProjectId,
      clockTolerance: 5,
      algorithms: ['RS256'],
    });
    if (typeof payload.sub !== 'string' || !payload.sub || payload.sub.length > 128) {
      return { ok: false, configured: true, status: 401, error: 'Firebase ID token has no valid user identity.' };
    }
    if (typeof payload.email === 'string' && payload.email && payload.email_verified !== true) {
      return { ok: false, configured: true, status: 403, error: 'Verify your email address before using Mimore services.' };
    }

    const firebaseUid = payload.sub;
    const displayName = typeof payload.name === 'string' ? payload.name : '';
    const picture = typeof payload.picture === 'string' ? payload.picture : '';
    return {
      ok: true,
      configured: true,
      token,
      user: {
        id: firebaseUidToUuid(firebaseUid),
        firebaseUid,
        email: typeof payload.email === 'string' ? payload.email : '',
        created_at: payload.auth_time ? new Date(Number(payload.auth_time) * 1000).toISOString() : null,
        user_metadata: {
          name: displayName,
          full_name: displayName,
          picture,
          avatar_url: picture,
        },
        app_metadata: { provider: payload.firebase?.sign_in_provider || 'firebase' },
      },
    };
  } catch {
    return { ok: false, configured: true, status: 401, error: 'Invalid or expired Firebase ID token.' };
  }
}

export function neonConfigError() {
  const cfg = getNeonConfig();
  if (!cfg.configured) return 'Set NEON_DATABASE_URL and FIREBASE_PROJECT_ID on the backend.';
  return '';
}
