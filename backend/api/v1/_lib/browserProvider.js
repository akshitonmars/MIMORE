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
const E2B_DEFAULT_TIMEOUT_MS = 600_000;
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
  let desktop = null;

  try {
    const api = await loadE2BSandbox(sandboxApi);
    desktop = await api.create({
      apiKey,
      resolution: [720, 1280],
      network: { allowPublicTraffic: true },
      timeoutMs,
    });

    // Give XFCE/X11 a moment to finish booting before launching Chrome on DISPLAY=:0
    if (typeof desktop.wait === 'function') {
      await desktop.wait(2000);
    } else {
      await new Promise((r) => setTimeout(r, 2000));
    }

    await desktop.commands.run(`mkdir -p ${CHROME_PROFILE_DIR}`);

    if (archiveBuffer && archiveBuffer.length > 0) {
      const arrayBuf = archiveBuffer.buffer.slice(
        archiveBuffer.byteOffset,
        archiveBuffer.byteOffset + archiveBuffer.byteLength,
      );
      await desktop.files.write('/tmp/mimore_profile.tar.gz', arrayBuf);
      await desktop.commands.run(
        `tar -xzf /tmp/mimore_profile.tar.gz -C ${CHROME_PROFILE_DIR} 2>/dev/null || true`,
      );
    }

    // Launch clean headed Chrome explicitly on DISPLAY=:0 in the background with ZERO CDP/automation flags.
    // Note: --disable-gpu / --disable-dev-shm-usage prevent Chrome's GPU process from rendering a black frame on Xvfb.
    const urlArg = shellEscapeSingle(safeUrl);
    await desktop.commands.run(
      `CHROME=$(command -v google-chrome || command -v google-chrome-stable || command -v chromium || command -v chromium-browser || true); ` +
        `DISPLAY=:0 "$CHROME" --user-data-dir=${CHROME_PROFILE_DIR} --no-first-run --no-default-browser-check --disable-gpu --disable-dev-shm-usage --window-position=0,0 --window-size=720,1280 --start-maximized ${urlArg} >/tmp/chrome.log 2>&1`,
      { background: true },
    );

    if (typeof desktop.wait === 'function') {
      await desktop.wait(3000);
    } else {
      await new Promise((r) => setTimeout(r, 3000));
    }

    // Confirm Chrome process, X11 display/window, and Chrome log diagnostics
    const procCheck = await desktop.commands.run(
      'echo "PROCS:"; pgrep -a chrome || pgrep -a chromium || echo "(none)"; ' +
        'echo "DPY:"; xdpyinfo -display :0 2>/dev/null | grep -E "dimensions|depth" | head -n 3; ' +
        'echo "CHROME_LOG:"; tail -n 12 /tmp/chrome.log 2>/dev/null || echo "(empty)"',
    ).catch(() => ({ stdout: '' }));
    console.log(`[browserProvider] e2b=${desktop.sandboxId} diag:\n${String(procCheck?.stdout || '').trim()}`);

    // Start FULL desktop stream (do NOT pass windowId)
    await desktop.stream.start({ requireAuth: true });
    // Restart x11vnc with -noxdamage + -threads + faster defer for responsive mobile streaming
    await desktop.commands.run(
      'if pgrep -x x11vnc >/dev/null; then pkill -x x11vnc; sleep 0.3; fi; ' +
        'x11vnc -bg -display :0 -forever -wait 80 -defer 30 -noxdamage -threads -shared -rfbport 5900 -usepw 2>/tmp/x11vnc_stderr.log; ' +
        'sleep 0.3; tail -n 5 /tmp/x11vnc_stderr.log 2>/dev/null || true',
    ).catch(() => {});

    // Quick screenshot byte-size sanity check (helps verify Chrome actually painted pixels on Xvfb)
    if (typeof desktop.screenshot === 'function') {
      try {
        const shot = await desktop.screenshot();
        console.log(`[browserProvider] e2b=${desktop.sandboxId} screenshot_bytes=${shot?.byteLength ?? shot?.length ?? 0}`);
      } catch (e) {
        console.log(`[browserProvider] e2b=${desktop.sandboxId} screenshot_err=${String(e?.message || e).slice(0, 80)}`);
      }
    }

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
        // Lighter Tight/JPEG settings cut initial mobile-network frame time dramatically.
        u.searchParams.set('quality', '4');
        u.searchParams.set('compression', '6');
        liveUrl = u.toString();
      } catch {
        liveUrl = rawLiveUrl;
      }
    }

    console.log(`[browserProvider] e2b=${desktop.sandboxId} liveUrl=${liveUrl}`);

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
 * Gracefully stops Chrome so SQLite flushes cookies, packs `/tmp/mimore_profile`
 * (excluding volatile caches to stay compact), returns raw tar.gz Buffer, and always kills the sandbox.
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
    await desktop.commands.run('pkill -TERM -f chrome || pkill -TERM -f chromium || true');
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
      await desktop.kill().catch(() => {});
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
    ['enter', 'enter'],
    ['return', 'enter'],
    ['backspace', 'backspace'],
    ['tab', 'tab'],
    ['escape', 'escape'],
    ['esc', 'escape'],
  ]);
  const safeKey = ALLOWED_KEYS.get(String(key || '').trim().toLowerCase()) || '';
  const safeText = String(text || '').slice(0, 512);

  try {
    const api = await loadE2BSandbox(sandboxApi);
    const desktop = await api.connect(id, { apiKey });
    if (safeText) {
      // NEVER log typed text (may be email, password, or 2FA code).
      await desktop.write(safeText, { chunkSize: 32, delayInMs: 12 });
    }
    if (safeKey) {
      await desktop.press(safeKey);
    } else if (pressEnter) {
      await desktop.press('enter');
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
