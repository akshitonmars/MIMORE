/**
 * Pluggable BrowserProvider abstraction supporting:
 * - Steel.dev (`steel`) — default for live 20 FPS WebRTC Desk runs (`hideOverlay=true&hideInteractionDialog=true`)
 * - E2B Desktop (`e2b`) — used for Two-Step "Clean Chrome" Google Sign-In (zero CDP flags)
 *   and optional fallback when `BROWSER_PROVIDER=e2b` or Steel returns quota/credit errors.
 */

import {
  detectBlockedOrLoginPage,
  filterRelevantLinks,
  isSafePublicHttpUrl,
  truncateMarkdown,
} from './cloudflareBrowser.js';
import {
  createSteelLiveSession,
  releaseSteelSession,
  sendSteelCommands,
} from './steelBrowser.js';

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
const CHROME_ARCHIVE_PATH = '/home/user/mimore_profile_export.tar.gz';
const CHROME_RESTORE_ARCHIVE_PATH = '/home/user/mimore_profile_restore.tar.gz';
const CHROME_CDP_PORT = 9222;
const CHROME_CDP_HELPER_PATH = '/home/user/mimore_cdp.py';
const CLEAN_CHROME_LOCKS_CMD =
  `rm -f ${CHROME_PROFILE_DIR}/SingletonLock ${CHROME_PROFILE_DIR}/SingletonSocket ${CHROME_PROFILE_DIR}/SingletonCookie`;
// Gracefully terminate ONLY the main Chrome browser process(es) (NOT --type=utility/NetworkService subprocesses!)
// so Chromium properly flushes all in-memory session cookies to SQLite before exiting.
const GRACEFUL_STOP_CHROME_CMD = [
  'for p in $(pgrep -x chrome || true); do',
  '  if [ -r "/proc/$p/cmdline" ] && ! tr "\\0" " " < "/proc/$p/cmdline" | grep -q -- "--type="; then',
  '    kill -TERM "$p" 2>/dev/null || true;',
  '  fi;',
  'done;',
  'for i in $(seq 1 20); do',
  '  pgrep -x chrome >/dev/null || break;',
  '  sleep 0.3;',
  'done;',
  'if pgrep -x chrome >/dev/null; then pkill -TERM -x chrome || true; sleep 0.8; fi',
].join(' ');
const CHECK_SQLITE_COOKIES_PY = `
import glob, json, os, sqlite3, sys
paths = sorted(glob.glob('/home/user/mimore_profile/*/Cookies') + glob.glob('/home/user/mimore_profile/*/Network/Cookies'))
auth_names = {'SID', '__Secure-1PSID', 'SAPISID', 'SSID', 'HSID', 'APISID', '__Secure-3PSID'}
total = 0
auth_hits = set()
files = []
for p in paths:
    size = os.path.getsize(p) if os.path.exists(p) else 0
    rows = 0
    try:
        con = sqlite3.connect(f'file:{p}?mode=ro&immutable=1', uri=True)
        cur = con.execute("SELECT name, host_key FROM cookies")
        for name, host in cur.fetchall():
            rows += 1
            if name in auth_names and 'google' in str(host):
                auth_hits.add(name)
        con.close()
    except Exception:
        pass
    total += rows
    files.append(f'{p}:{size}:{rows}')
print(json.dumps({'total': total, 'hasGoogleAuth': len(auth_hits) > 0, 'authNames': sorted(auth_hits), 'files': files}))
`.trim();
const CHROME_COMMON_FLAGS =
  `--user-data-dir=${CHROME_PROFILE_DIR} --password-store=basic ` +
  `--no-first-run --no-default-browser-check --disable-gpu --disable-dev-shm-usage`;
const SLIM_TAR_EXCLUDES = [
  '*/Cache*',
  '*/Code Cache*',
  '*/GPUCache*',
  '*/GrShaderCache*',
  '*/ShaderCache*',
  '*/Service Worker*',
  '*/IndexedDB*',
  '*/File System*',
  '*/Extensions*',
  '*/component_crx_cache*',
  '*/OptGuideOnDeviceModel*',
  '*/optimization_guide_model_store*',
  '*/WasmTtsEngine*',
  '*/OnDeviceHeadSuggestModel*',
  '*/Subresource Filter*',
  '*/Safe Browsing*',
  '*/BrowserMetrics*',
  '*/hyphen-data*',
  '*/Dictionaries*',
  '*/PepperFlash*',
  '*/Crashpad*',
  '*.pma',
  '*.crx',
  'Singleton*',
].map((p) => `--exclude='${p}'`).join(' ');

// In-memory cache of live E2B Desk sandbox handles for low-latency commands on the warm worker.
const activeE2BDeskHandles = new Map();

/**
 * Zero-dependency Python 3 CDP client written inside the E2B sandbox.
 * Talks exclusively to http://127.0.0.1:9222 (never exposes port 9222 publicly).
 * Supports: navigate, eval, snapshot, screenshot, cookies, click, scroll, type, press.
 */
const MIMORE_CDP_PY = `
import base64, hashlib, json, os, socket, struct, sys, time, urllib.request

CDP_HOST = '127.0.0.1'
CDP_PORT = ${CHROME_CDP_PORT}

def http_json(path, timeout=4.0):
    req = urllib.request.Request(f'http://{CDP_HOST}:{CDP_PORT}{path}')
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode('utf-8'))

def pick_target():
    targets = http_json('/json/list')
    for t in targets:
        if t.get('type') == 'page' and t.get('webSocketDebuggerUrl'):
            return t
    ver = http_json('/json/version')
    return {'webSocketDebuggerUrl': ver['webSocketDebuggerUrl']}

class SimpleWS:
    def __init__(self, ws_url, timeout=15.0):
        without_scheme = ws_url.split('://', 1)[1]
        host_port, path = without_scheme.split('/', 1)
        path = '/' + path
        if ':' in host_port:
            host, port = host_port.split(':', 1)
            port = int(port)
        else:
            host, port = host_port, 80
        self.sock = socket.create_connection((host, port), timeout=timeout)
        self.sock.settimeout(timeout)
        key = base64.b64encode(os.urandom(16)).decode('ascii')
        req = (
            f'GET {path} HTTP/1.1\\r\\n'
            f'Host: {host}:{port}\\r\\n'
            f'Upgrade: websocket\\r\\n'
            f'Connection: Upgrade\\r\\n'
            f'Sec-WebSocket-Key: {key}\\r\\n'
            f'Sec-WebSocket-Version: 13\\r\\n\\r\\n'
        )
        self.sock.sendall(req.encode('ascii'))
        buf = b''
        while b'\\r\\n\\r\\n' not in buf:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise RuntimeError('WS handshake failed')
            buf += chunk
        self.extra = buf.split(b'\\r\\n\\r\\n', 1)[1]
        self.seq = 0

    def _recv_exact(self, n):
        out = bytearray()
        if self.extra:
            take = min(n, len(self.extra))
            out.extend(self.extra[:take])
            self.extra = self.extra[take:]
        while len(out) < n:
            chunk = self.sock.recv(n - len(out))
            if not chunk:
                raise RuntimeError('WS closed')
            out.extend(chunk)
        return bytes(out)

    def send_text(self, text):
        payload = text.encode('utf-8')
        header = bytearray([0x81])
        length = len(payload)
        mask = os.urandom(4)
        if length < 126:
            header.append(0x80 | length)
        elif length < 65536:
            header.append(0x80 | 126)
            header.extend(struct.pack('!H', length))
        else:
            header.append(0x80 | 127)
            header.extend(struct.pack('!Q', length))
        header.extend(mask)
        masked = bytes(b ^ mask[i & 3] for i, b in enumerate(payload))
        self.sock.sendall(bytes(header) + masked)

    def recv_text(self):
        chunks = []
        in_fragment = False
        while True:
            b0, b1 = self._recv_exact(2)
            fin = bool(b0 & 0x80)
            opcode = b0 & 0x0F
            length = b1 & 0x7F
            if length == 126:
                length = struct.unpack('!H', self._recv_exact(2))[0]
            elif length == 127:
                length = struct.unpack('!Q', self._recv_exact(8))[0]
            masked = bool(b1 & 0x80)
            mask = self._recv_exact(4) if masked else None
            data = self._recv_exact(length)
            if mask:
                data = bytes(b ^ mask[i & 3] for i, b in enumerate(data))
            if opcode == 9:
                # pong
                hdr = bytearray([0x8A, 0x80])
                m = os.urandom(4)
                hdr.extend(m)
                self.sock.sendall(bytes(hdr))
                continue
            if opcode == 10:
                continue
            if opcode == 8:
                raise RuntimeError('WS closed by peer')
            if opcode == 1:
                chunks = [data]
                in_fragment = not fin
                if fin:
                    return data.decode('utf-8', errors='replace')
            elif opcode == 0 and in_fragment:
                chunks.append(data)
                if fin:
                    return b''.join(chunks).decode('utf-8', errors='replace')

    def call(self, method, params=None):
        self.seq += 1
        cid = self.seq
        msg = {'id': cid, 'method': method}
        if params:
            msg['params'] = params
        self.send_text(json.dumps(msg))
        while True:
            raw = self.recv_text()
            obj = json.loads(raw)
            if obj.get('id') == cid:
                if 'error' in obj:
                    raise RuntimeError(str(obj['error']))
                return obj.get('result', {})

    def close(self):
        try:
            self.sock.close()
        except Exception:
            pass

EXTRACT_JS = r"""(() => {
  const url = location.href || '';
  const title = document.title || '';
  const body = document.body;
  const text = body ? (body.innerText || body.textContent || '').replace(/\\n{3,}/g, '\\n\\n').trim() : '';
  const links = [];
  const seen = new Set();
  for (const a of document.querySelectorAll('a[href]')) {
    const href = a.href || '';
    if (!href.startsWith('http') || seen.has(href)) continue;
    seen.add(href);
    const label = (a.innerText || a.getAttribute('aria-label') || '').trim().slice(0, 120);
    links.push({ url: href, text: label });
    if (links.length >= 40) break;
  }
  const maxScroll = Math.max(0, (document.documentElement.scrollHeight || 0) - window.innerHeight);
  return { url, title, text: text.slice(0, 18000), links, maxScroll };
})()"""

def main():
    payload = json.loads(sys.stdin.read() or '{}')
    action = payload.get('action', '')
    if action == 'cookies':
        # Prefer Network.getAllCookies on a page target (captures HttpOnly + __Secure-* cookies reliably).
        try:
            target = pick_target()
            ws = SimpleWS(target['webSocketDebuggerUrl'], timeout=10.0)
            try:
                res = ws.call('Network.getAllCookies')
            except Exception:
                res = ws.call('Storage.getCookies')
        except Exception:
            ver = http_json('/json/version')
            ws = SimpleWS(ver['webSocketDebuggerUrl'], timeout=10.0)
            res = ws.call('Storage.getCookies')
        try:
            cookies = []
            for c in res.get('cookies', []):
                same_site = c.get('sameSite')
                if same_site not in ('Strict', 'Lax', 'None'):
                    same_site = 'Lax'
                cookies.append({
                    'name': c.get('name', ''),
                    'value': c.get('value', ''),
                    'domain': c.get('domain', ''),
                    'path': c.get('path', '/'),
                    'expires': float(c.get('expires', -1)),
                    'httpOnly': bool(c.get('httpOnly', False)),
                    'secure': bool(c.get('secure', False)),
                    'sameSite': same_site,
                })
            print(json.dumps({'ok': True, 'storageState': {'cookies': cookies, 'origins': []}}))
        finally:
            ws.close()
        return

    target = pick_target()
    ws = SimpleWS(target['webSocketDebuggerUrl'], timeout=20.0)
    try:
        if action == 'navigate':
            url = payload.get('url', 'about:blank')
            ws.call('Page.enable')
            ws.call('Page.navigate', {'url': url})
            is_spa = any(h in url for h in ('mail.google.com', 'docs.google.com', 'drive.google.com', 'calendar.google.com', 'sheets.google.com'))
            if is_spa:
                deadline = time.time() + 7.5
                time.sleep(2.0)
                while time.time() < deadline:
                    try:
                        probe = ws.call('Runtime.evaluate', {'expression': 'document.body ? (document.body.innerText || "").length : 0', 'returnByValue': True})
                        if int(probe.get('result', {}).get('value') or 0) > 250:
                            break
                    except Exception:
                        pass
                    time.sleep(0.5)
            else:
                time.sleep(2.2)
            print(json.dumps({'ok': True, 'url': url}))
        elif action == 'snapshot':
            res = ws.call('Runtime.evaluate', {'expression': EXTRACT_JS, 'returnByValue': True})
            val = res.get('result', {}).get('value') or {}
            print(json.dumps({'ok': True, 'result': val}))
        elif action == 'screenshot':
            res = ws.call('Page.captureScreenshot', {'format': 'png'})
            print(json.dumps({'ok': True, 'data': res.get('data', '')}))
        elif action == 'evaluate':
            expr = payload.get('script', 'null')
            res = ws.call('Runtime.evaluate', {'expression': expr, 'returnByValue': True, 'awaitPromise': True})
            print(json.dumps({'ok': True, 'result': res.get('result', {}).get('value')}))
        elif action == 'scroll':
            dy = int(payload.get('amount', 500))
            ws.call('Runtime.evaluate', {'expression': f'window.scrollBy(0, {dy}); true;'})
            time.sleep(0.4)
            print(json.dumps({'ok': True}))
        elif action == 'click':
            x = float(payload.get('x', 0))
            y = float(payload.get('y', 0))
            ws.call('Input.dispatchMouseEvent', {'type': 'mousePressed', 'x': x, 'y': y, 'button': 'left', 'clickCount': 1})
            ws.call('Input.dispatchMouseEvent', {'type': 'mouseReleased', 'x': x, 'y': y, 'button': 'left', 'clickCount': 1})
            time.sleep(0.5)
            print(json.dumps({'ok': True}))
        elif action == 'type':
            text = str(payload.get('text', ''))
            if text:
                ws.call('Input.insertText', {'text': text})
            print(json.dumps({'ok': True}))
        elif action == 'press':
            key = str(payload.get('key', 'Enter'))
            if key.lower() == 'return':
                key = 'Enter'
            ws.call('Input.dispatchKeyEvent', {'type': 'keyDown', 'key': key})
            ws.call('Input.dispatchKeyEvent', {'type': 'keyUp', 'key': key})
            print(json.dumps({'ok': True}))
        else:
            print(json.dumps({'ok': False, 'error': 'unknown_action'}))
    finally:
        ws.close()

if __name__ == '__main__':
    try:
        main()
    except Exception as e:
        print(json.dumps({'ok': False, 'error': str(e)[:180]}))
        sys.exit(1)
`.trim();

function extractDomainSafe(url) {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return '';
  }
}

async function writeCdpHelperFile(desktop) {
  // Write via shell base64 as the sandbox user into /home/user to avoid /tmp permission denied errors.
  const b64 = Buffer.from(MIMORE_CDP_PY, 'utf8').toString('base64');
  try {
    await desktop.commands.run(
      `rm -f ${CHROME_CDP_HELPER_PATH} && printf %s ${shellEscapeSingle(b64)} | base64 -d > ${CHROME_CDP_HELPER_PATH} && chmod 644 ${CHROME_CDP_HELPER_PATH}`,
    );
  } catch {
    if (desktop.files?.write) {
      await desktop.files.write(CHROME_CDP_HELPER_PATH, MIMORE_CDP_PY);
    }
  }
}

async function checkSqliteCookiesOnVm(desktop) {
  try {
    const b64 = Buffer.from(CHECK_SQLITE_COOKIES_PY, 'utf8').toString('base64');
    const res = await desktop.commands.run(
      `printf %s ${shellEscapeSingle(b64)} | base64 -d | python3 -`,
    );
    const raw = String(res?.stdout || '').trim().split('\n').filter(Boolean).pop() || '{}';
    return JSON.parse(raw);
  } catch {
    return { total: 0, hasGoogleAuth: false, authNames: [], files: [] };
  }
}

async function runE2BCdpAction(desktop, payload) {
  const b64 = Buffer.from(JSON.stringify(payload || {})).toString('base64');
  const res = await desktop.commands.run(
    `printf %s ${shellEscapeSingle(b64)} | base64 -d | python3 ${CHROME_CDP_HELPER_PATH}`,
  );
  const raw = String(res?.stdout || '').trim();
  const lines = raw.split('\n').filter(Boolean);
  const last = lines[lines.length - 1] || '{}';
  try {
    const parsed = JSON.parse(last);
    if (payload?.action && payload.action !== 'type') {
      console.log(`[DeskBrowser] cdp action=${payload.action} ok=${Boolean(parsed?.ok)}${parsed?.error ? ` err=${String(parsed.error).slice(0, 80)}` : ''}`);
    }
    return parsed;
  } catch {
    console.warn(`[DeskBrowser] cdp invalid json action=${payload?.action || 'unknown'}`);
    return { ok: false, error: 'Invalid CDP helper response' };
  }
}

async function waitForCdpReady(desktop, { timeoutMs = 10_000 } = {}) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const check = await desktop.commands.run(
        `curl -fsS --max-time 2 http://127.0.0.1:${CHROME_CDP_PORT}/json/version >/dev/null && echo READY || true`,
      );
      if (String(check?.stdout || '').includes('READY')) return true;
    } catch {
      // retry
    }
    await new Promise((r) => setTimeout(r, 400));
  }
  return false;
}

async function createE2BSandboxWithFallback(api, { apiKey, resolution, timeoutMs }) {
  try {
    return await api.create({
      apiKey,
      resolution,
      timeoutMs,
      lifecycle: { onTimeout: 'pause' },
      network: { allowPublicTraffic: true },
    });
  } catch (createErr) {
    const msg = String(createErr?.message || createErr);
    if (/lifecycle|onTimeout|pause/i.test(msg)) {
      console.warn('[browserProvider] lifecycle.onTimeout unsupported; falling back to timeoutMs + setTimeout');
      const sbx = await api.create({
        apiKey,
        resolution,
        timeoutMs,
        network: { allowPublicTraffic: true },
      });
      if (typeof sbx.setTimeout === 'function') {
        await sbx.setTimeout(timeoutMs).catch(() => {});
      }
      return sbx;
    }
    throw createErr;
  }
}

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
    desktop = await createE2BSandboxWithFallback(api, {
      apiKey,
      resolution: [540, 960],
      timeoutMs,
    });

    if (archiveBuffer && archiveBuffer.length > 0) {
      await desktop.commands.run(`mkdir -p ${CHROME_PROFILE_DIR}`);
      const arrayBuf = archiveBuffer.buffer.slice(
        archiveBuffer.byteOffset,
        archiveBuffer.byteOffset + archiveBuffer.byteLength,
      );
      await desktop.files.write(CHROME_RESTORE_ARCHIVE_PATH, arrayBuf);
      await desktop.commands.run(
        `tar -xzf ${CHROME_RESTORE_ARCHIVE_PATH} -C ${CHROME_PROFILE_DIR} 2>/dev/null || true; rm -f ${CHROME_RESTORE_ARCHIVE_PATH}`,
      );
    } else {
      await desktop.commands.run(`mkdir -p ${CHROME_PROFILE_DIR}`);
    }

    // Always clean stale Chrome lock files before launching.
    await desktop.commands.run(CLEAN_CHROME_LOCKS_CMD).catch(() => {});

    // Launch clean headed Chrome strictly non-blocking (NEVER await the Chrome process).
    // --password-store=basic ensures cookies decrypt reliably even if restored on a fresh VM.
    // Zero CDP/automation flags so Google Sign-In succeeds without v3/signin/rejected.
    const urlArg = shellEscapeSingle(safeUrl);
    const chromeHandle = await desktop.commands.run(
      `DISPLAY=:0 nohup google-chrome ${CHROME_COMMON_FLAGS} ` +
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
  { env = process.env, sandboxApi = null, waitFlushMs = 2000, extractStorageState = true } = {},
) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  if (!apiKey) return { ok: false, status: 503, error: 'E2B_API_KEY is not configured.' };
  const id = String(sessionId || '').trim();
  if (!id) return { ok: false, status: 400, error: 'Missing session_id' };

  let desktop = null;
  let api = null;
  let paused = false;
  let storageState = null;
  let hasGoogleAuth = false;
  let returningNotSignedIn = false;
  try {
    api = await loadE2BSandbox(sandboxApi);
    desktop = await api.connect(id, { apiKey });
    if (typeof desktop.setTimeout === 'function') {
      await desktop.setTimeout(E2B_SAVE_TIMEOUT_MS).catch(() => {});
    }
    // Gracefully stop ONLY the main Chrome browser PID so NetworkService flushes all cookies to SQLite!
    const preStopProc = await desktop.commands.run(
      `ps -eo pid,user,comm | grep -i chrom | head -n 8 || true`,
    ).catch(() => ({ stdout: '' }));
    console.log(`[DeskBrowser] pre_stop_procs=${String(preStopProc?.stdout || '').trim().replace(/\s+/g, ',') || 'none'}`);
    await desktop.commands.run(GRACEFUL_STOP_CHROME_CMD);
    if (waitFlushMs > 0) {
      await new Promise((r) => setTimeout(r, Math.min(800, waitFlushMs)));
    }
    await desktop.commands.run(CLEAN_CHROME_LOCKS_CMD).catch(() => {});

    // Check SQLite cookie DB directly FIRST (zero Chrome relaunch needed, zero cookie side effects!).
    const dbCheck = await checkSqliteCookiesOnVm(desktop);
    console.log(
      `[DeskBrowser] save_db_check total=${dbCheck.total} hasGoogleAuth=${dbCheck.hasGoogleAuth} ` +
        `authNames=${(dbCheck.authNames || []).join(',') || 'none'} files=${(dbCheck.files || []).join(',') || 'none'}`,
    );

    let cookieCount = Number(dbCheck.total || 0);
    hasGoogleAuth = Boolean(dbCheck.hasGoogleAuth);

    // Optional Playwright storageState export + secondary CDP cookie check AFTER graceful flush.
    if (extractStorageState) {
      try {
        await writeCdpHelperFile(desktop);
        await desktop.commands.run(CLEAN_CHROME_LOCKS_CMD).catch(() => {});
        const cdpProc = await desktop.commands.run(
          `DISPLAY=:0 nohup google-chrome ${CHROME_COMMON_FLAGS} ` +
            `--remote-debugging-port=${CHROME_CDP_PORT} --window-size=1280,800 --window-position=0,0 "about:blank" >/dev/null 2>&1 &`,
          { background: true, timeoutMs: 0 },
        );
        if (cdpProc && typeof cdpProc.disconnect === 'function') {
          cdpProc.disconnect().catch(() => {});
        }
        const ready = await waitForCdpReady(desktop, { timeoutMs: 6000 });
        if (ready) {
          const out = await runE2BCdpAction(desktop, { action: 'cookies' });
          if (out?.ok && Array.isArray(out?.storageState?.cookies)) {
            storageState = out.storageState;
            cookieCount = Math.max(cookieCount, storageState.cookies.length);
            const cNames = new Set(storageState.cookies.map((c) => c?.name).filter(Boolean));
            const cdpGoogleAuth = ['SID', '__Secure-1PSID', 'SAPISID', 'SSID', 'HSID', 'APISID'].some((n) => cNames.has(n));
            if (cdpGoogleAuth) hasGoogleAuth = true;
            console.log(
              `[DeskBrowser] save_cookie_check count=${storageState.cookies.length} hasGoogleAuth=${cdpGoogleAuth} ` +
                `names=${[...cNames].slice(0, 12).join(',') || 'none'}`,
            );
          }
        }
      } catch (err) {
        console.warn('[browserProvider] storageState export skipped:', String(err?.message || err).slice(0, 100));
      } finally {
        await desktop.commands.run(GRACEFUL_STOP_CHROME_CMD).catch(() => {});
        await desktop.commands.run(CLEAN_CHROME_LOCKS_CMD).catch(() => {});
      }
    }

    // Only reject if BOTH SQLite AND CDP confirm zero Google auth cookies.
    const verifiedEmpty = (dbCheck.files?.length > 0 && !dbCheck.hasGoogleAuth) || (storageState !== null && !hasGoogleAuth);
    if (extractStorageState && verifiedEmpty && !hasGoogleAuth) {
      returningNotSignedIn = true;
      await desktop.commands.run(CLEAN_CHROME_LOCKS_CMD).catch(() => {});
      const relaunch = await desktop.commands.run(
        `DISPLAY=:0 nohup google-chrome ${CHROME_COMMON_FLAGS} ` +
          `--window-size=540,960 --window-position=0,0 ${shellEscapeSingle(DEFAULT_START_URL)} >/dev/null 2>&1 &`,
        { background: true, timeoutMs: 0 },
      ).catch(() => null);
      if (relaunch && typeof relaunch.disconnect === 'function') {
        relaunch.disconnect().catch(() => {});
      }
      return {
        ok: false,
        status: 409,
        code: 'NOT_SIGNED_IN',
        cookieCount,
        hasGoogleAuth: false,
        error: "Google sign-in isn't finished yet. Complete sign-in (and 2FA) until you see your Google Account, then tap Save again.",
      };
    }

    await desktop.commands.run(
      `rm -f ${CHROME_ARCHIVE_PATH} && tar ${SLIM_TAR_EXCLUDES} -czf ${CHROME_ARCHIVE_PATH} -C ${CHROME_PROFILE_DIR} .`,
    );

    const bytes = await desktop.files.read(CHROME_ARCHIVE_PATH, { format: 'bytes' });
    const archiveBuffer = Buffer.from(bytes || []);
    await desktop.commands.run(`rm -f ${CHROME_ARCHIVE_PATH}`).catch(() => {});
    if (archiveBuffer.length === 0) {
      return { ok: false, status: 502, error: 'Captured browser profile archive was empty.' };
    }
    console.log(`[browserProvider] e2b=${id} archive_bytes=${archiveBuffer.length}`);

    return {
      ok: true,
      archiveBuffer,
      storageState,
      cookieCount,
      hasGoogleAuth,
      sandboxId: id,
      get paused() { return paused; },
    };
  } catch (err) {
    console.warn('[browserProvider] E2B save archive failed:', String(err?.message || err).slice(0, 140));
    return { ok: false, status: 502, error: 'Could not save browser login snapshot.' };
  } finally {
    if (!returningNotSignedIn) {
      activeE2BDeskHandles.delete(id);
      if (desktop) {
        if (typeof desktop.pause === 'function') {
          try {
            await desktop.pause();
            paused = true;
          } catch {
            await desktop.kill().catch(() => {});
            paused = false;
          }
        } else {
          await desktop.kill().catch(() => {});
          paused = false;
        }
      } else if (api && typeof api.pause === 'function') {
        try {
          await api.pause(id, { apiKey });
          paused = true;
        } catch {
          await api.kill?.(id, { apiKey }).catch(() => {});
          paused = false;
        }
      } else if (api && typeof api.kill === 'function') {
        await api.kill(id, { apiKey }).catch(() => {});
        paused = false;
      }
    }
  }
}

/**
 * Pauses an E2B sandbox (NEVER kills it unless pause is unsupported/fails).
 */
export async function pauseE2BSandbox(sessionId, { env = process.env, sandboxApi = null } = {}) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  const id = String(sessionId || '').trim();
  if (!id || !apiKey) return { ok: false, paused: false };
  const cached = activeE2BDeskHandles.get(id) || null;
  activeE2BDeskHandles.delete(id);
  try {
    const api = cached ? null : await loadE2BSandbox(sandboxApi);
    const desktop = cached || await api.connect(id, { apiKey });
    if (typeof desktop.pause === 'function') {
      await desktop.pause();
      return { ok: true, paused: true };
    }
    if (api && typeof api.pause === 'function') {
      await api.pause(id, { apiKey });
      return { ok: true, paused: true };
    }
    await desktop.kill?.().catch(() => {});
    return { ok: true, paused: false };
  } catch (err) {
    console.warn('[browserProvider] E2B pause failed:', String(err?.message || err).slice(0, 120));
    return { ok: false, paused: false };
  }
}

async function resolveE2BDeskHandle(sessionId, { env = process.env, sandboxApi = null } = {}) {
  const id = String(sessionId || '').trim();
  if (!id) return null;
  const cached = activeE2BDeskHandles.get(id);
  if (cached) return cached;
  const apiKey = String(env.E2B_API_KEY || '').trim();
  if (!apiKey) return null;
  const api = await loadE2BSandbox(sandboxApi);
  const desktop = await api.connect(id, { apiKey });
  activeE2BDeskHandles.set(id, desktop);
  return desktop;
}

/**
 * Resumes the user's paused E2B sandbox (or boots a fresh one and unpacks the decrypted
 * `mimore_profile.tar.gz`), launches Chrome on `--user-data-dir=/home/user/mimore_profile`
 * with `--password-store=basic --remote-debugging-port=9222`, and exposes the live stream URL.
 *
 * Inside the sandbox, CDP lives at `http://127.0.0.1:9222` (so in-sandbox Playwright can call
 * `chromium.connectOverCDP("http://127.0.0.1:9222")`; from Vercel serverless we drive CDP over
 * the zero-dependency `/tmp/mimore_cdp.py` helper inside the VM so port 9222 stays private).
 */
export async function createE2BDeskSession({
  pausedSandboxId = '',
  archiveBuffer = null,
  loadArchiveFallback = null,
  startUrl = 'about:blank',
  timeoutMs = E2B_DEFAULT_TIMEOUT_MS,
  env = process.env,
  sandboxApi = null,
  onNewSandboxId = null,
} = {}) {
  const apiKey = String(env.E2B_API_KEY || '').trim();
  if (!apiKey) {
    return { ok: false, status: 503, error: 'E2B_API_KEY is not configured.' };
  }
  const safeUrl = isSafePublicHttpUrl(startUrl) ? startUrl : 'about:blank';
  const api = await loadE2BSandbox(sandboxApi);

  let desktop = null;
  let profileRestored = false;
  let resumedFromPaused = false;

  // 1. Prefer resuming the user's paused E2B VM directly (instant warm cookies + state).
  const candidateId = String(pausedSandboxId || '').trim();
  if (candidateId) {
    try {
      desktop = await api.connect(candidateId, { apiKey });
      if (typeof desktop.setTimeout === 'function') {
        await desktop.setTimeout(timeoutMs).catch(() => {});
      }
      profileRestored = true;
      resumedFromPaused = true;
    } catch (resumeErr) {
      console.warn('[DeskBrowser] paused VM resume failed; recreating:', String(resumeErr?.message || resumeErr).slice(0, 120));
      desktop = null;
    }
  }

  // 2. Fallback: create a fresh E2B VM with public traffic and unpack decrypted profile archive.
  try {
    if (!desktop) {
      desktop = await createE2BSandboxWithFallback(api, {
        apiKey,
        resolution: [1280, 800],
        timeoutMs,
      });
      await desktop.commands.run(`mkdir -p ${CHROME_PROFILE_DIR}`);
      const fallbackBuf = archiveBuffer && archiveBuffer.length > 0
        ? archiveBuffer
        : (typeof loadArchiveFallback === 'function' ? await loadArchiveFallback().catch(() => null) : null);
      if (fallbackBuf && fallbackBuf.length > 0) {
        const arrayBuf = fallbackBuf.buffer.slice(
          fallbackBuf.byteOffset,
          fallbackBuf.byteOffset + fallbackBuf.byteLength,
        );
        await desktop.files.write(CHROME_RESTORE_ARCHIVE_PATH, arrayBuf);
        await desktop.commands.run(
          `tar -xzf ${CHROME_RESTORE_ARCHIVE_PATH} -C ${CHROME_PROFILE_DIR} 2>/dev/null || true; rm -f ${CHROME_RESTORE_ARCHIVE_PATH}`,
        );
        profileRestored = true;
      }
    }

    // 3. Gracefully stop ONLY the main Chrome browser PID (flushes SQLite cookies), clean locks, launch Chrome with CDP.
    await desktop.commands.run(`if pgrep -x chrome >/dev/null; then ${GRACEFUL_STOP_CHROME_CMD}; fi`).catch(() => {});
    await desktop.commands.run(CLEAN_CHROME_LOCKS_CMD).catch(() => {});

    const urlArg = shellEscapeSingle(safeUrl);
    const chromeHandle = await desktop.commands.run(
      `DISPLAY=:0 nohup google-chrome ${CHROME_COMMON_FLAGS} ` +
        `--remote-debugging-port=${CHROME_CDP_PORT} ` +
        `--window-size=1280,800 --window-position=0,0 ${urlArg} >/dev/null 2>&1 &`,
      { background: true, timeoutMs: 0 },
    );
    if (chromeHandle && typeof chromeHandle.disconnect === 'function') {
      chromeHandle.disconnect().catch(() => {});
    }

    // Write zero-dependency CDP helper into /home/user (owned by sandbox user) and wait for localhost:9222.
    await writeCdpHelperFile(desktop);
    const dirCheck = await desktop.commands.run(
      `stat -c '%n:%s' ${CHROME_PROFILE_DIR}/Default/Network/Cookies ${CHROME_PROFILE_DIR}/Default/Cookies ${CHROME_PROFILE_DIR}/Local\\ State 2>/dev/null || true`,
    ).catch(() => ({ stdout: '' }));
    console.log(`[DeskBrowser] profile_files=${String(dirCheck?.stdout || '').trim().replace(/\s+/g, ',') || 'none'}`);
    const cdpReady = await waitForCdpReady(desktop, { timeoutMs: 10_000 });
    if (!cdpReady) {
      console.warn(`[DeskBrowser] CDP port ${CHROME_CDP_PORT} did not become ready on ${desktop.sandboxId}`);
    } else {
      const ck = await runE2BCdpAction(desktop, { action: 'cookies' }).catch(() => null);
      if (ck?.ok && Array.isArray(ck?.storageState?.cookies)) {
        const cNames = new Set(ck.storageState.cookies.map((c) => c?.name).filter(Boolean));
        const hasGoogleAuth = ['SID', '__Secure-1PSID', 'SAPISID', 'SSID'].some((n) => cNames.has(n));
        console.log(
          `[DeskBrowser] desk_cookie_check count=${ck.storageState.cookies.length} hasGoogleAuth=${hasGoogleAuth} hasSID=${cNames.has('SID')} has1PSID=${cNames.has('__Secure-1PSID')}`,
        );
      }
    }

    // 4. Restart stale x11vnc/websockify on resumed VMs so the reconnected SDK instance
    // owns a fresh stream URL + authKey (otherwise getAuthKey()/getUrl() throw in memory).
    try {
      await desktop.commands.run(
        'if pgrep -x x11vnc >/dev/null || pgrep -f websockify >/dev/null; then pkill -x x11vnc || true; pkill -f websockify || true; sleep 0.4; fi',
      ).catch(() => {});
      await desktop.stream.start({ requireAuth: true });
    } catch (streamErr) {
      const msg = String(streamErr?.message || streamErr);
      if (/already running/i.test(msg)) {
        await desktop.commands.run('pkill -9 -x x11vnc || true; pkill -9 -f websockify || true; sleep 0.5').catch(() => {});
        await desktop.stream.start({ requireAuth: true });
      } else {
        throw streamErr;
      }
    }

    const authKey = typeof desktop.stream.getAuthKey === 'function' ? desktop.stream.getAuthKey() : '';
    const appendReconnect = (urlStr) => {
      if (!urlStr) return '';
      try {
        const u = new URL(urlStr);
        u.searchParams.set('reconnect', 'true');
        u.searchParams.set('reconnect_delay', '1000');
        return u.toString();
      } catch {
        const sep = urlStr.includes('?') ? '&' : '?';
        return `${urlStr}${sep}reconnect=true&reconnect_delay=1000`;
      }
    };

    const viewOnlyUrl = appendReconnect(desktop.stream.getUrl({
      ...(authKey ? { authKey } : {}),
      autoConnect: true,
      viewOnly: true,
      resize: 'scale',
    }));
    const interactiveUrl = appendReconnect(desktop.stream.getUrl({
      ...(authKey ? { authKey } : {}),
      autoConnect: true,
      viewOnly: false,
      resize: 'scale',
    }));

    activeE2BDeskHandles.set(desktop.sandboxId, desktop);
    if (typeof onNewSandboxId === 'function' && (!resumedFromPaused || desktop.sandboxId !== candidateId)) {
      await Promise.resolve(onNewSandboxId(desktop.sandboxId)).catch(() => {});
    }

    console.log(`[DeskBrowser] provider=e2b profileRestored=${profileRestored} sandboxId=${desktop.sandboxId}`);

    return {
      ok: true,
      provider: 'e2b',
      profile_restored: profileRestored,
      resumed_from_paused: resumedFromPaused,
      cdp_endpoint: `http://127.0.0.1:${CHROME_CDP_PORT}`,
      session_id: desktop.sandboxId,
      live_url: interactiveUrl,
      view_only_url: viewOnlyUrl,
      interactive_url: interactiveUrl,
    };
  } catch (err) {
    if (desktop) {
      if (typeof desktop.pause === 'function') {
        await desktop.pause().catch(() => desktop.kill?.().catch(() => {}));
      } else {
        await desktop.kill?.().catch(() => {});
      }
      activeE2BDeskHandles.delete(desktop.sandboxId);
    }
    console.warn('[DeskBrowser] E2B desk session failed:', String(err?.message || err).slice(0, 140));
    return { ok: false, status: 502, error: 'Could not resume saved browser session.' };
  }
}

export async function sendE2BCommands(sessionId, commands = [], { env = process.env, sandboxApi = null } = {}) {
  try {
    const desktop = await resolveE2BDeskHandle(sessionId, { env, sandboxApi });
    if (!desktop) return { ok: false, status: 404, results: [], error: 'E2B session not found' };
    const results = [];
    for (const cmd of commands || []) {
      const name = String(cmd?.command || '').toLowerCase();
      if (name === 'navigate' && cmd.url) {
        results.push(await runE2BCdpAction(desktop, { action: 'navigate', url: String(cmd.url) }));
      } else if (name === 'scroll') {
        results.push(await runE2BCdpAction(desktop, { action: 'scroll', amount: Number(cmd.amount || 500) }));
      } else if (name === 'evaluate' && cmd.script) {
        results.push(await runE2BCdpAction(desktop, { action: 'evaluate', script: String(cmd.script) }));
      } else if (name === 'click') {
        results.push(await runE2BCdpAction(desktop, { action: 'click', x: cmd.x || 0, y: cmd.y || 0 }));
      } else if (name === 'type' && cmd.text) {
        results.push(await runE2BCdpAction(desktop, { action: 'type', text: String(cmd.text) }));
      } else if (name === 'press' && cmd.key) {
        results.push(await runE2BCdpAction(desktop, { action: 'press', key: String(cmd.key) }));
      } else if (name === 'getcookies') {
        results.push(await runE2BCdpAction(desktop, { action: 'cookies' }));
      } else if (name === 'wait') {
        await new Promise((r) => setTimeout(r, Math.min(5000, Math.max(100, Number(cmd.ms || 800)))));
        results.push({ ok: true });
      } else {
        results.push({ ok: true });
      }
    }
    return { ok: true, results };
  } catch (err) {
    return { ok: false, status: 502, results: [], error: String(err?.message || err).slice(0, 100) };
  }
}

export async function captureE2BSnapshot(sessionId, { fallbackUrl = '', env = process.env, sandboxApi = null } = {}) {
  try {
    const desktop = await resolveE2BDeskHandle(sessionId, { env, sandboxApi });
    if (!desktop) {
      return { ok: false, status: 404, url: fallbackUrl, title: '', markdown: '', links: [], snapshotText: '', maxScroll: 0 };
    }
    const res = await runE2BCdpAction(desktop, { action: 'snapshot' });
    const evalObj = res?.result || {};
    const pageUrl = String(evalObj?.url || fallbackUrl || '').trim();
    const safeUrl = isSafePublicHttpUrl(pageUrl) ? pageUrl : fallbackUrl;
    const title = String(evalObj?.title || extractDomainSafe(safeUrl)).trim().slice(0, 120);
    const rawBody = String(evalObj?.text || '').trim();
    console.log(`[DeskBrowser] snapshot_meta host=${extractDomainSafe(safeUrl) || 'unknown'} textLen=${rawBody.length}`);
    const markdown = truncateMarkdown(rawBody, 16000);
    const links = filterRelevantLinks(evalObj?.links || [], safeUrl, 25);
    const maxScroll = Math.max(0, Number(evalObj?.maxScroll) || 0);
    const blockCheck = detectBlockedOrLoginPage({ url: safeUrl, title, markdown, httpStatus: 200 });
    return {
      ok: !blockCheck.needs_user_browser && markdown.length > 0,
      needs_user_browser: blockCheck.needs_user_browser,
      reason: blockCheck.reason || null,
      url: safeUrl,
      fallback_url: safeUrl,
      title,
      markdown,
      links,
      snapshotText: markdown.slice(0, 4000),
      maxScroll,
      source: 'e2b',
    };
  } catch (err) {
    return { ok: false, status: 502, error: String(err?.message || err).slice(0, 100), url: fallbackUrl, title: '', markdown: '', links: [], snapshotText: '', maxScroll: 0 };
  }
}

export async function captureE2BScreenshot(sessionId, { env = process.env, sandboxApi = null } = {}) {
  try {
    const desktop = await resolveE2BDeskHandle(sessionId, { env, sandboxApi });
    if (!desktop) return '';
    const cdpShot = await runE2BCdpAction(desktop, { action: 'screenshot' });
    if (cdpShot?.ok && typeof cdpShot.data === 'string' && cdpShot.data.length > 100) {
      return cdpShot.data;
    }
    if (typeof desktop.screenshot === 'function') {
      const bytes = await desktop.screenshot();
      if (bytes && bytes.length > 0) {
        return Buffer.from(bytes).toString('base64');
      }
    }
    return '';
  } catch {
    return '';
  }
}

export async function highlightAndActE2B(sessionId, act, { env = process.env, sandboxApi = null } = {}) {
  const target = act?.target || act || {};
  const label = String(target.label || target.name || target.text || '').trim();
  const desktop = await resolveE2BDeskHandle(sessionId, { env, sandboxApi });
  if (!desktop) return { ok: false };
  if (label) {
    const safeLabel = JSON.stringify(label.toLowerCase());
    await runE2BCdpAction(desktop, {
      action: 'evaluate',
      script: `(() => {
        const want = ${safeLabel};
        const els = [...document.querySelectorAll('a, button, [role="button"], input[type="submit"], [tabindex]')];
        const hit = els.find(el => ((el.innerText || el.getAttribute('aria-label') || el.value || '').toLowerCase()).includes(want));
        if (hit) { hit.scrollIntoView({block:'center'}); hit.click(); return true; }
        return false;
      })()`,
    });
    return { ok: true };
  }
  if (Number.isFinite(act?.x) && Number.isFinite(act?.y)) {
    return runE2BCdpAction(desktop, { action: 'click', x: act.x, y: act.y });
  }
  return { ok: false };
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
