/**
 * Pluggable BrowserProvider abstraction supporting:
 * - Steel.dev (`steel`) — default for live 20 FPS WebRTC Desk runs (`hideOverlay=true&hideInteractionDialog=true`)
 * - E2B Desktop (`e2b`) — used for Two-Step "Clean Chrome" Google Sign-In (zero CDP flags)
 *   and optional fallback when `BROWSER_PROVIDER=e2b` or Steel returns quota/credit errors.
 */

import { isSafePublicHttpUrl } from './cloudflareBrowser.js';
import { createSteelLiveSession, releaseSteelSession, sendSteelCommands } from './steelBrowser.js';

let cachedSandboxApi = null;
async function loadE2BSandbox(sandboxApiOverride = null) {
  if (sandboxApiOverride) return sandboxApiOverride;
  if (cachedSandboxApi) return cachedSandboxApi;
  const mod = await import('@e2b/desktop');
  cachedSandboxApi = mod.Sandbox;
  return cachedSandboxApi;
}

const DEFAULT_START_URL = 'https://accounts.google.com';
const E2B_DEFAULT_TIMEOUT_MS = 900_000;
const E2B_SAVE_TIMEOUT_MS = 300_000;
const CHROME_PROFILE_DIR = '/home/user/mimore_profile';
const CHROME_ARCHIVE_PATH = '/tmp/profile.tar.gz';

export function resolveBrowserProvider(env = process.env, preferred = '') {
  const explicit = String(preferred || env.BROWSER_PROVIDER || '').trim().toLowerCase();
  if (explicit === 'e2b' && String(env.E2B_API_KEY || '').trim()) return 'e2b';
  if (explicit === 'steel' && String(env.STEEL_API_KEY || '').trim()) return 'steel';
  if (String(env.STEEL_API_KEY || '').trim()) return 'steel';
  if (String(env.E2B_API_KEY || '').trim()) return 'e2b';
  return 'steel';
}

function shellEscapeSingle(value) {
  return `'${String(value || '').replace(/'/g, `'\\''`)}'`;
}

/**
 * Starts a clean headed Chrome browser inside an E2B Desktop sandbox with NO CDP/automation flags
 * so Google Sign-In never trips `v3/signin/rejected`.
 */
export async function createE2BCleanChromeSession({
  startUrl = DEFAULT_START_URL,
  archiveBuffer = null,
  env = process.env,
  sandboxApi = null,
  timeoutMs = E2B_DEFAULT_TIMEOUT_MS,
} = {}) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, status: 503, error: 'E2B_API_KEY is not configured.' };
  }
  const safeUrl = isSafePublicHttpUrl(startUrl) ? startUrl : DEFAULT_START_URL;
  const startedAt = Date.now();
  let desktop = null;

  try {
    const api = await loadE2BSandbox(sandboxApi);
    try {
      desktop = await api.create({
        apiKey,
        resolution: [540, 960],
        timeoutMs,
        lifecycle: { onTimeout: 'pause' },
        network: { allowPublicTraffic: true },
      });
    } catch (createErr) {
      const msg = String(createErr?.message || createErr);
      if (/lifecycle|onTimeout|pause/i.test(msg)) {
        console.warn('[browserProvider] lifecycle.onTimeout unsupported; falling back to timeoutMs + setTimeout');
        desktop = await api.create({
          apiKey,
          resolution: [540, 960],
          timeoutMs,
          network: { allowPublicTraffic: true },
        });
        if (typeof desktop.setTimeout === 'function') {
          await desktop.setTimeout(timeoutMs).catch(() => {});
        }
      } else {
        throw createErr;
      }
    }

    if (archiveBuffer && archiveBuffer.length > 0) {
      await desktop.commands.run(`mkdir -p ${CHROME_PROFILE_DIR}`);
      const arrayBuf = archiveBuffer.buffer.slice(
        archiveBuffer.byteOffset,
        archiveBuffer.byteOffset + archiveBuffer.byteLength,
      );
      await desktop.files.write('/tmp/mimore_profile.tar.gz', arrayBuf);
      await desktop.commands.run(
        `tar -xzf /tmp/mimore_profile.tar.gz -C ${CHROME_PROFILE_DIR} 2>/dev/null || true`,
      );
    } else {
      await desktop.commands.run(`mkdir -p ${CHROME_PROFILE_DIR}`);
    }

    // Launch clean headed Chrome strictly non-blocking (NEVER await the Chrome process).
    // google-chrome is pre-installed on E2B Desktop; zero CDP/automation flags so Google Sign-In succeeds.
    const urlArg = shellEscapeSingle(safeUrl);
    const chromeHandle = await desktop.commands.run(
      `DISPLAY=:0 nohup google-chrome --user-data-dir=${CHROME_PROFILE_DIR} ` +
        `--no-first-run --no-default-browser-check --disable-gpu --disable-dev-shm-usage ` +
        `--window-size=540,960 --window-position=0,0 ${urlArg} >/dev/null 2>&1 &`,
      { background: true, timeoutMs: 0 },
    );
    if (chromeHandle && typeof chromeHandle.disconnect === 'function') {
      chromeHandle.disconnect().catch(() => {});
    }

    await new Promise((r) => setTimeout(r, 2500));

    // Start FULL desktop stream (do NOT pass windowId)
    await desktop.stream.start({ requireAuth: true });

    const authKey = typeof desktop.stream.getAuthKey === 'function' ? desktop.stream.getAuthKey() : '';
    const rawLiveUrl = desktop.stream.getUrl({
      ...(authKey ? { authKey } : {}),
      autoConnect: true,
      viewOnly: false,
      resize: 'scale',
    });
    let liveUrl = rawLiveUrl;
    if (rawLiveUrl) {
      try {
        const u = new URL(rawLiveUrl);
        u.searchParams.set('reconnect', 'true');
        u.searchParams.set('reconnect_delay', '1000');
        liveUrl = u.toString();
      } catch {
        const sep = rawLiveUrl.includes('?') ? '&' : '?';
        liveUrl = `${rawLiveUrl}${sep}reconnect=true&reconnect_delay=1000`;
      }
    }

    console.log(`[browserProvider] e2b=${desktop.sandboxId} ready_ms=${Date.now() - startedAt}`);

    if (!desktop.sandboxId || !liveUrl) {
      await desktop.kill().catch(() => {});
      return { ok: false, status: 502, error: 'Failed to start clean browser stream.' };
    }

    return {
      ok: true,
      provider: 'e2b',
      session_id: desktop.sandboxId,
      live_url: liveUrl,
      interactive_url: liveUrl,
      view_only_url: liveUrl,
    };
  } catch (err) {
    if (desktop) {
      await desktop.kill().catch(() => {});
    }
    console.warn('[browserProvider] E2B clean chrome create failed:', String(err?.message || err).slice(0, 140));
    return { ok: false, status: 502, error: 'Could not start clean browser session.' };
  }
}

/**
 * Extends the active E2B sandbox timeout so the VM never expires while signing in or checking 2FA.
 */
export async function keepAliveE2BSandbox(
  sessionId,
  { timeoutMs = E2B_DEFAULT_TIMEOUT_MS, env = process.env, sandboxApi = null } = {},
) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  const id = String(sessionId || '').trim();
  if (!apiKey) return { ok: false, status: 503, error: 'E2B_API_KEY is not configured.' };
  if (!id) return { ok: false, status: 400, error: 'Missing session_id' };

  try {
    const api = await loadE2BSandbox(sandboxApi);
    const desktop = await api.connect(id, { apiKey });
    if (typeof desktop.setTimeout === 'function') {
      await desktop.setTimeout(timeoutMs);
    } else if (typeof api.setTimeout === 'function') {
      await api.setTimeout(id, timeoutMs, { apiKey });
    }
    return { ok: true, timeout_ms: timeoutMs };
  } catch (err) {
    console.warn('[browserProvider] E2B keepalive failed:', String(err?.message || err).slice(0, 120));
    return { ok: false, status: 502, error: 'Could not extend browser session.' };
  }
}

/**
 * Extends timeout, gracefully stops Chrome so SQLite flushes cookies, packs `/home/user/mimore_profile`
 * (excluding volatile caches to stay compact), returns raw tar.gz Buffer, and pauses the sandbox
 * (falling back to kill if pause is unsupported).
 */
export async function saveE2BProfileArchive(
  sessionId,
  { env = process.env, sandboxApi = null, waitFlushMs = 2000 } = {},
) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  if (!apiKey) return { ok: false, status: 503, error: 'E2B_API_KEY is not configured.' };
  const id = String(sessionId || '').trim();
  if (!id) return { ok: false, status: 400, error: 'Missing session_id' };

  let desktop = null;
  let api = null;
  try {
    api = await loadE2BSandbox(sandboxApi);
    desktop = await api.connect(id, { apiKey });
    if (typeof desktop.setTimeout === 'function') {
      await desktop.setTimeout(E2B_SAVE_TIMEOUT_MS).catch(() => {});
    }
    await desktop.commands.run('pkill -TERM chrome || true');
    if (waitFlushMs > 0) {
      await new Promise((r) => setTimeout(r, waitFlushMs));
    }
    await desktop.commands.run(
      `tar --exclude='*/Cache/*' --exclude='*/Code Cache/*' --exclude='*/GPUCache/*' ` +
        `--exclude='*/GrShaderCache/*' --exclude='*/ShaderCache/*' --exclude='*/Service Worker/CacheStorage/*' ` +
        `--exclude='*/Crashpad/*' --exclude='Singleton*' ` +
        `-czf ${CHROME_ARCHIVE_PATH} -C ${CHROME_PROFILE_DIR} .`,
    );

    const bytes = await desktop.files.read(CHROME_ARCHIVE_PATH, { format: 'bytes' });
    const archiveBuffer = Buffer.from(bytes || []);
    if (archiveBuffer.length === 0) {
      return { ok: false, status: 502, error: 'Captured browser profile archive was empty.' };
    }
    return { ok: true, archiveBuffer };
  } catch (err) {
    console.warn('[browserProvider] E2B save archive failed:', String(err?.message || err).slice(0, 140));
    return { ok: false, status: 502, error: 'Could not save browser login snapshot.' };
  } finally {
    if (desktop) {
      if (typeof desktop.pause === 'function') {
        await desktop.pause().catch(() => desktop.kill().catch(() => {}));
      } else {
        await desktop.kill().catch(() => {});
      }
    } else if (api && typeof api.pause === 'function') {
      await api.pause(id, { apiKey }).catch(() => api.kill?.(id, { apiKey }).catch(() => {}));
    } else if (api && typeof api.kill === 'function') {
      await api.kill(id, { apiKey }).catch(() => {});
    }
  }
}

export async function typeInE2BSession(
  sessionId,
  { text = '', pressEnter = false, key = '', env = process.env, sandboxApi = null } = {},
) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  const id = String(sessionId || '').trim();
  if (!apiKey) return { ok: false, status: 503, error: 'E2B_API_KEY is not configured.' };
  if (!id) return { ok: false, status: 400, error: 'Missing session_id' };

  const ALLOWED_KEYS = new Map([
    ['return', 'Return'],
    ['enter', 'Return'],
    ['backspace', 'BackSpace'],
    ['tab', 'Tab'],
  ]);
  const safeKey = ALLOWED_KEYS.get(String(key || '').trim().toLowerCase()) || '';
  const safeText = String(text || '').slice(0, 512);

  try {
    const api = await loadE2BSandbox(sandboxApi);
    const desktop = await api.connect(id, { apiKey });
    if (safeText) {
      // CRITICAL PRIVACY RULE: NEVER log typed text (passwords/2FA pass through here).
      await desktop.write(safeText, { chunkSize: 50, delayInMs: 15 });
    }
    if (safeKey) {
      await desktop.press(safeKey);
    } else if (pressEnter) {
      await desktop.press('Return');
    }
    return { ok: true };
  } catch (err) {
    console.warn('[browserProvider] E2B input failed:', String(err?.message || err).slice(0, 100));
    return { ok: false, status: 502, error: 'Could not send keyboard input.' };
  }
}

export async function killE2BSandbox(sessionId, { env = process.env, sandboxApi = null } = {}) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  const id = String(sessionId || '').trim();
  if (!id || !apiKey) return { ok: false };
  try {
    const api = await loadE2BSandbox(sandboxApi);
    if (typeof api.kill === 'function') {
      await api.kill(id, { apiKey });
    } else {
      const desktop = await api.connect(id, { apiKey });
      await desktop.kill();
    }
    return { ok: true };
  } catch {
    return { ok: false };
  }
}

/**
 * Unified BrowserProvider entry point for Desk runs.
 * Falls back cleanly from Steel -> E2B if Steel returns quota/credit errors (402/429) and E2B is configured.
 */
export async function createSession({
  ownerUid = '',
  mode = 'research', // 'research' | 'signin'
  startUrl = DEFAULT_START_URL,
  profileData = null,
  env = process.env,
  fetchImpl = fetch,
  signal = null,
  sandboxApi = null,
  steelCreateFn = createSteelLiveSession,
  onProfileUsed = null,
  onProfileExpired = null,
} = {}) {
  if (mode === 'signin') {
    return createE2BCleanChromeSession({
      startUrl,
      archiveBuffer: profileData?.archiveBuffer || null,
      env,
      sandboxApi,
    });
  }

  const preferred = resolveBrowserProvider(env);
  if (preferred === 'steel') {
    const steelRes = await steelCreateFn({
      env,
      fetchImpl,
      signal,
      ownerUserId: ownerUid,
      profileId: profileData?.steelProfileId || '',
      persistProfile: Boolean(profileData?.persistProfile),
      onProfileUsed,
      onProfileExpired,
    });
    if (steelRes?.ok) {
      // Optional cookie injection when portable storageState exists
      const cookies = profileData?.storageState?.cookies;
      if (Array.isArray(cookies) && cookies.length > 0 && steelRes.session_id) {
        await sendSteelCommands(
          steelRes.session_id,
          [{ command: 'setCookies', cookies }],
          { env, fetchImpl, signal },
        ).catch(() => {});
      }
      return { ...steelRes, provider: 'steel' };
    }
    // Fall back to E2B Desktop when Steel is out of credits (402/429) and E2B is configured.
    if ((steelRes?.status === 402 || steelRes?.status === 429) && String(env.E2B_API_KEY || '').trim()) {
      console.warn(`[browserProvider] Steel returned HTTP ${steelRes.status}; falling back to E2B Desktop.`);
      return createE2BCleanChromeSession({
        startUrl,
        archiveBuffer: profileData?.archiveBuffer || null,
        env,
        sandboxApi,
      });
    }
    return { ...steelRes, provider: 'steel' };
  }

  return createE2BCleanChromeSession({
    startUrl,
    archiveBuffer: profileData?.archiveBuffer || null,
    env,
    sandboxApi,
  });
}

export async function getStreamUrl(sessionId, { provider = 'steel', env = process.env, sandboxApi = null } = {}) {
  if (provider === 'e2b') {
    const apiKey = String(env.E2B_API_KEY || '').trim();
    if (!apiKey || !sessionId) return '';
    try {
      const api = await loadE2BSandbox(sandboxApi);
      const desktop = await api.connect(sessionId, { apiKey });
      const authKey = typeof desktop.stream.getAuthKey === 'function' ? desktop.stream.getAuthKey() : '';
      return desktop.stream.getUrl({ ...(authKey ? { authKey } : {}), autoConnect: true, resize: 'scale' }) || '';
    } catch {
      return '';
    }
  }
  return '';
}

export async function saveProfileSnapshot(sessionId, { provider = 'e2b', env = process.env, sandboxApi = null } = {}) {
  if (provider === 'e2b') {
    return saveE2BProfileArchive(sessionId, { env, sandboxApi });
  }
  return { ok: false, status: 400, error: 'Snapshot save requires E2B clean chrome session.' };
}

export async function releaseSession(sessionId, { provider = 'steel', env = process.env, fetchImpl = fetch, sandboxApi = null } = {}) {
  if (provider === 'e2b') {
    return killE2BSandbox(sessionId, { env, sandboxApi });
  }
  return releaseSteelSession(sessionId, { env, fetchImpl });
}
