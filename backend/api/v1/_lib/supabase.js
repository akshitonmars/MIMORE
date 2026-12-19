/**
 * Zero-dependency Supabase Auth + PostgREST client for Mimore serverless endpoints.
 * Reads configuration exclusively from server environment variables.
 */

export function getSupabaseConfig(env = process.env) {
  const url = String(env.SUPABASE_URL || '').trim().replace(/\/+$/, '');
  const anonKey = String(env.SUPABASE_ANON_KEY || '').trim();
  const serviceRoleKey = String(env.SUPABASE_SERVICE_ROLE_KEY || '').trim();
  const googleWebClientId = String(env.GOOGLE_WEB_CLIENT_ID || '').trim();
  return {
    url,
    anonKey,
    serviceRoleKey,
    googleWebClientId,
    configured: Boolean(url && (anonKey || serviceRoleKey)),
    adminConfigured: Boolean(url && serviceRoleKey),
    googleAuthConfigured: Boolean(url && (anonKey || serviceRoleKey) && googleWebClientId),
  };
}

export function extractBearerToken(req) {
  const header = String(req?.headers?.authorization || req?.headers?.Authorization || '').trim();
  if (!header.toLowerCase().startsWith('bearer ')) return '';
  return header.slice(7).trim();
}

export async function verifySupabaseUser(req, env = process.env, fetchImpl = fetch) {
  const cfg = getSupabaseConfig(env);
  if (!cfg.configured) {
    return { ok: false, configured: false, status: 503, error: 'Supabase authentication is not configured on the backend yet.' };
  }
  const token = extractBearerToken(req);
  if (!token) {
    return { ok: false, configured: true, status: 401, error: 'Missing Authorization Bearer token.' };
  }

  try {
    const apiKey = cfg.anonKey || cfg.serviceRoleKey;
    const res = await fetchImpl(`${cfg.url}/auth/v1/user`, {
      method: 'GET',
      headers: {
        apikey: apiKey,
        Authorization: `Bearer ${token}`,
      },
    });
    if (!res.ok) {
      return { ok: false, configured: true, status: 401, error: 'Invalid or expired session token.' };
    }
    const user = await res.json();
    if (!user?.id) {
      return { ok: false, configured: true, status: 401, error: 'Unable to resolve authenticated user.' };
    }
    return { ok: true, configured: true, user, token };
  } catch (err) {
    return {
      ok: false,
      configured: true,
      status: 502,
      error: `Authentication verification failed: ${err?.message || 'network error'}`,
    };
  }
}

export async function supabaseRestRequest(path, {
  method = 'GET',
  body,
  userToken = '',
  useServiceRole = false,
  prefer = '',
  env = process.env,
  fetchImpl = fetch,
} = {}) {
  const cfg = getSupabaseConfig(env);
  if (!cfg.configured) {
    return { ok: false, status: 503, error: 'Supabase is not configured.' };
  }
  const key = useServiceRole && cfg.serviceRoleKey ? cfg.serviceRoleKey : (cfg.anonKey || cfg.serviceRoleKey);
  const auth = useServiceRole && cfg.serviceRoleKey ? cfg.serviceRoleKey : (userToken || key);
  const headers = {
    apikey: key,
    Authorization: `Bearer ${auth}`,
    'Content-Type': 'application/json',
  };
  if (prefer) headers.Prefer = prefer;

  const res = await fetchImpl(`${cfg.url}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });

  const text = await res.text();
  let json = null;
  if (text) {
    try {
      json = JSON.parse(text);
    } catch {
      json = null;
    }
  }

  return {
    ok: res.ok,
    status: res.status,
    data: json,
    error: res.ok ? null : (json?.message || json?.error_description || json?.error || text || `HTTP ${res.status}`),
  };
}

export async function deleteSupabaseAuthUser(userId, env = process.env, fetchImpl = fetch) {
  const cfg = getSupabaseConfig(env);
  if (!cfg.adminConfigured) {
    return {
      ok: false,
      status: 503,
      error: 'Account deletion requires SUPABASE_SERVICE_ROLE_KEY on the backend.',
    };
  }
  const res = await fetchImpl(`${cfg.url}/auth/v1/admin/users/${encodeURIComponent(userId)}`, {
    method: 'DELETE',
    headers: {
      apikey: cfg.serviceRoleKey,
      Authorization: `Bearer ${cfg.serviceRoleKey}`,
    },
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    return { ok: false, status: res.status, error: text || `Delete user HTTP ${res.status}` };
  }
  return { ok: true, status: 200 };
}
