import test from 'node:test';
import assert from 'node:assert/strict';
import {
  decryptProfileBuffer,
  encryptProfileBuffer,
  handleBrowserProfileInput,
  handleCancelBrowserProfileSession,
  handleCreateBrowserProfileSession,
  handleDeleteBrowserProfile,
  handleGetBrowserProfile,
  handleKeepAliveBrowserProfileSession,
  handleSaveBrowserProfile,
  sanitizeProfileId,
} from '../api/v1/_lib/browserProfiles.js';
import {
  createE2BCleanChromeSession,
  createE2BDeskSession,
  createSession,
  keepAliveE2BSandbox,
  pauseE2BSandbox,
  resolveBrowserProvider,
  saveE2BProfileArchive,
  typeInE2BSession,
} from '../api/v1/_lib/browserProvider.js';
import {
  classifyIrreversibleWebAction,
  inferAuthenticatedSeedUrl,
  IRREVERSIBLE_ACTION_GUARDRAIL_NOTE,
  PERSISTENT_PROFILE_ACTIVE_NOTE,
  shouldPersistBrowserProfile,
  shouldUseSavedE2BProfile,
} from '../api/v1/_lib/deskEngine.js';
import { createSteelLiveSession } from '../api/v1/_lib/steelBrowser.js';

function createMockSql() {
  const rows = new Map();
  const vms = new Map();
  const sql = async (strings, ...values) => {
    const q = strings.join(' ').replace(/\s+/g, ' ').trim();
    if (/CREATE TABLE|ALTER TABLE/i.test(q)) return [];
    if (/FROM public\.user_vms/i.test(q) && /SELECT/i.test(q)) {
      const r = vms.get(String(values[0]));
      return r ? [r] : [];
    }
    if (/INSERT INTO public\.user_vms/i.test(q)) {
      const uid = String(values[0]);
      vms.set(uid, {
        owner_uid: uid,
        sandbox_id: String(values[1] || ''),
        status: String(values[2] || 'paused'),
        updated_at: new Date().toISOString(),
      });
      return [];
    }
    if (/DELETE FROM public\.user_vms/i.test(q)) {
      vms.delete(String(values[0]));
      return [];
    }
    if (/SELECT owner_uid/i.test(q)) {
      const uid = String(values[0]);
      const r = rows.get(uid);
      if (!r) return [];
      return [{
        ...r,
        has_snapshot: Boolean(r.storage_state_enc || r.profile_archive_enc || r.profile_archive_path || r.steel_profile_id),
      }];
    }
    if (/INSERT INTO public\.user_browser_profiles/i.test(q)) {
      const uid = String(values[0]);
      const steel_profile_id = String(values[1] || '');
      const storage_state_enc = String(values[2] || '');
      const profile_archive_enc = String(values[3] || '');
      const profile_archive_path = String(values[4] || '');
      const provider = String(values[5] || 'e2b');
      const status = String(values[6] || 'none');
      const account_hint = String(values[7] || 'Google & saved sites');
      const last_used_at = values[8] || null;
      const prev = rows.get(uid);
      rows.set(uid, {
        owner_uid: uid,
        steel_profile_id: steel_profile_id || prev?.steel_profile_id || '',
        storage_state_enc: storage_state_enc || prev?.storage_state_enc || '',
        profile_archive_enc: profile_archive_enc || prev?.profile_archive_enc || '',
        profile_archive_path: profile_archive_path || prev?.profile_archive_path || '',
        provider,
        status,
        account_hint,
        last_used_at: last_used_at || prev?.last_used_at || null,
        updated_at: new Date().toISOString(),
      });
      return [];
    }
    if (/UPDATE public\.user_browser_profiles SET last_used_at/i.test(q)) {
      const prev = rows.get(String(values[0]));
      if (prev) prev.last_used_at = new Date().toISOString();
      return [];
    }
    if (/DELETE FROM public\.user_browser_profiles/i.test(q)) {
      rows.delete(String(values[0]));
      return [];
    }
    if (/FROM public\.desk_live_sessions/i.test(q)) return [];
    return [];
  };
  sql._rows = rows;
  sql._vms = vms;
  return sql;
}

function mockRes() {
  return {
    statusCode: 200,
    body: null,
    status(c) { this.statusCode = c; return this; },
    json(b) { this.body = b; return this; },
  };
}

const UID = '11111111-1111-5111-8111-111111111111';
const verifyUserOk = async () => ({ ok: true, user: { id: UID } });
const verifyClientOk = () => true;
const env = {
  STEEL_API_KEY: 'sk_test_steel',
  E2B_API_KEY: 'e2b_test_key',
  PROFILE_ENCRYPTION_KEY: '0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef',
};

test('sanitizeProfileId validates safe ids and AES-256-GCM round-trips archive bytes', () => {
  assert.equal(sanitizeProfileId('prof_abc-123'), 'prof_abc-123');
  assert.equal(sanitizeProfileId('bad/id?x=1'), '');
  const payload = Buffer.from('fake-chrome-profile-tar-gz-bytes');
  const enc = encryptProfileBuffer(payload, env);
  assert.notEqual(enc, payload.toString('utf8'));
  const dec = decryptProfileBuffer(enc, env);
  assert.deepEqual(dec, payload);
});

test('shouldPersistBrowserProfile, planner notes, and irreversible action guardrail work', () => {
  assert.equal(shouldPersistBrowserProfile('Best budget phones under 25000 in India'), false);
  assert.equal(shouldPersistBrowserProfile('Sign in to my Amazon account'), true);
  assert.ok(PERSISTENT_PROFILE_ACTIVE_NOTE.includes('PERSISTENT_PROFILE_ACTIVE'));
  assert.ok(PERSISTENT_PROFILE_ACTIVE_NOTE.includes('This browser may not be secure'));
  assert.ok(IRREVERSIBLE_ACTION_GUARDRAIL_NOTE.includes('APPROVAL_GUARDRAIL'));

  assert.equal(classifyIrreversibleWebAction('Compare specs', 'https://example.com'), null);
  const send = classifyIrreversibleWebAction('Send email', 'https://mail.google.com/mail/u/0/#inbox');
  assert.equal(send.domain, 'mail.google.com');
  assert.ok(classifyIrreversibleWebAction('Place order', 'https://amazon.in/checkout'));
  assert.ok(classifyIrreversibleWebAction('Delete repository', 'https://github.com/u/r'));
  assert.ok(classifyIrreversibleWebAction('Publish post', 'https://notion.so/page'));
});

test('GET -> POST session -> POST save -> POST cancel -> DELETE portable encrypted lifecycle', async () => {
  const sql = createMockSql();

  const resNone = mockRes();
  await handleGetBrowserProfile({ method: 'GET', headers: {} }, resNone, { env, sql, verifyUserFn: verifyUserOk, verifyClientFn: verifyClientOk });
  assert.equal(resNone.statusCode, 200);
  assert.equal(resNone.body.connected, false);
  assert.equal(resNone.body.status, 'none');

  // Create E2B Clean Chrome session
  const resStart = mockRes();
  await handleCreateBrowserProfileSession(
    { method: 'POST', headers: {}, body: { start_url: 'https://accounts.google.com' } },
    resStart,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      createCleanChromeFn: async () => ({
        ok: true,
        provider: 'e2b',
        session_id: 'sbx_clean_001',
        live_url: 'https://vnc.e2b.dev/?auth=secret',
      }),
    },
  );
  assert.equal(resStart.statusCode, 200);
  assert.equal(resStart.body.provider, 'e2b');
  assert.equal(resStart.body.session_id, 'sbx_clean_001');
  assert.equal(resStart.body.live_url, 'https://vnc.e2b.dev/?auth=secret');

  // Save encrypted archive snapshot
  const resSave = mockRes();
  await handleSaveBrowserProfile(
    { method: 'POST', headers: {}, body: { session_id: 'sbx_clean_001' } },
    resSave,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      saveArchiveFn: async () => ({
        ok: true,
        archiveBuffer: Buffer.from('tar-gz-cookies'),
        storageState: { cookies: [{ name: 'SID', value: 'abc', domain: '.google.com' }], origins: [] },
        paused: true,
      }),
    },
  );
  assert.equal(resSave.statusCode, 200);
  assert.equal(resSave.body.connected, true);
  assert.equal(resSave.body.status, 'ready');
  assert.equal(resSave.body.vm_paused, true);
  assert.equal(resSave.body.has_storage_state, true);
  assert.ok(sql._rows.get(UID).profile_archive_enc.includes('.'));
  assert.ok(sql._rows.get(UID).storage_state_enc.includes('.'));
  assert.equal(sql._vms.get(UID).sandbox_id, 'sbx_clean_001');
  assert.equal(sql._vms.get(UID).status, 'paused');

  // GET confirms ready without ever leaking encrypted payload
  const resReady = mockRes();
  await handleGetBrowserProfile({ method: 'GET', headers: {} }, resReady, { env, sql, verifyUserFn: verifyUserOk, verifyClientFn: verifyClientOk });
  assert.equal(resReady.body.connected, true);
  assert.equal(resReady.body.status, 'ready');
  assert.equal(resReady.body.profile_archive_enc, undefined);
  assert.equal(resReady.body.storage_state_enc, undefined);

  // Keepalive extends timeout to 15 minutes
  let keepAliveCalled = null;
  const resKeepAlive = mockRes();
  await handleKeepAliveBrowserProfileSession(
    { method: 'POST', headers: {}, body: { session_id: 'sbx_clean_001' } },
    resKeepAlive,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      keepAliveFn: async (sid, opts) => { keepAliveCalled = { sid, timeoutMs: opts.timeoutMs }; return { ok: true, timeout_ms: opts.timeoutMs }; },
    },
  );
  assert.equal(resKeepAlive.statusCode, 200);
  assert.equal(resKeepAlive.body.timeout_ms, 900_000);
  assert.equal(keepAliveCalled.sid, 'sbx_clean_001');
  assert.equal(keepAliveCalled.timeoutMs, 900_000);

  // Send keyboard input to active E2B session
  let capturedInput = null;
  const resInput = mockRes();
  await handleBrowserProfileInput(
    { method: 'POST', headers: {}, body: { session_id: 'sbx_clean_001', text: 'user@example.com', press_enter: true } },
    resInput,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      typeFn: async (sid, opts) => { capturedInput = { sid, text: opts.text, pressEnter: opts.pressEnter }; return { ok: true }; },
    },
  );
  assert.equal(resInput.statusCode, 200);
  assert.equal(capturedInput.sid, 'sbx_clean_001');
  assert.equal(capturedInput.text, 'user@example.com');
  assert.equal(capturedInput.pressEnter, true);

  // Cancel kills sandbox without wiping saved login
  let killedId = '';
  const resCancel = mockRes();
  await handleCancelBrowserProfileSession(
    { method: 'POST', headers: {}, body: { session_id: 'sbx_cancel_002' } },
    resCancel,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      killSandboxFn: async (id) => { killedId = id; return { ok: true }; },
    },
  );
  assert.equal(resCancel.statusCode, 200);
  assert.equal(killedId, 'sbx_cancel_002');
  assert.equal(sql._rows.get(UID).status, 'ready');

  // DELETE wipes saved login
  const resDel = mockRes();
  await handleDeleteBrowserProfile({ method: 'DELETE', headers: {} }, resDel, { env, sql, verifyUserFn: verifyUserOk, verifyClientFn: verifyClientOk });
  assert.equal(resDel.statusCode, 200);
  assert.equal(resDel.body.connected, false);
  assert.equal(sql._rows.has(UID), false);
  assert.equal(sql._vms.has(UID), false);
});

test('BrowserProvider resolves steel by default and falls back to E2B on Steel 402/429', async () => {
  assert.equal(resolveBrowserProvider(env), 'steel');
  assert.equal(resolveBrowserProvider({ ...env, BROWSER_PROVIDER: 'e2b' }), 'e2b');

  let e2bCreateOpts = null;
  const fakeSandboxApi = {
    async create(opts) {
      e2bCreateOpts = opts;
      return {
        sandboxId: 'sbx_fallback_1',
        commands: { async run() { return { stdout: '' }; } },
        files: { async write() {} },
        stream: {
          async start() {},
          getAuthKey() { return 'tok'; },
          getUrl() { return 'https://vnc.e2b.dev/fallback'; },
        },
        async kill() {},
      };
    },
  };

  const fallbackRes = await createSession({
    ownerUid: UID,
    mode: 'research',
    env,
    sandboxApi: fakeSandboxApi,
    steelCreateFn: async () => ({ ok: false, status: 402, error: 'Quota exceeded' }),
  });
  assert.ok(e2bCreateOpts);
  assert.equal(e2bCreateOpts.network?.allowPublicTraffic, true);
  assert.equal(fallbackRes.ok, true);
  assert.equal(fallbackRes.provider, 'e2b');
});

test('createSteelLiveSession attaches profileId, respects persistProfile, and falls back on 404/409', async () => {
  const bodies = [];
  let expiredCalled = false;
  const fetch404 = async (_url, init) => {
    bodies.push(JSON.parse(init.body));
    if (bodies.length === 1) return { ok: false, status: 404, text: async () => 'not found' };
    return {
      ok: true,
      status: 200,
      json: async () => ({ id: 'sess_fallback', debugUrl: 'https://app.steel.dev/v1/sessions/sess_fallback/debug?token=abc' }),
    };
  };
  const r404 = await createSteelLiveSession({
    env,
    fetchImpl: fetch404,
    profileId: 'prof_stale',
    persistProfile: false,
    onProfileExpired: async () => { expiredCalled = true; },
  });
  assert.equal(r404.ok, true);
  assert.equal(expiredCalled, true);
  assert.equal(bodies[0].profileId, 'prof_stale');
  assert.equal(bodies[0].persistProfile, false);
  assert.equal(bodies[1].profileId, undefined);
});

test('E2B clean chrome session uses 540x960, 15m auto-pause timeout, non-blocking Chrome, reconnect URL, keepalive, input, and pause-on-save', async () => {
  let createOpts = null;
  const ranCommands = [];
  const timeouts = [];
  const written = [];
  const pressed = [];
  let paused = false;
  let killed = false;

  const fakeDesktop = {
    sandboxId: 'sbx_fast_1',
    commands: {
      async run(cmd, opts) {
        ranCommands.push({ cmd, opts });
        return { stdout: '', disconnect: async () => {} };
      },
    },
    files: {
      async write() {},
      async read() { return Buffer.from('tar-bytes'); },
    },
    stream: {
      async start() {},
      getAuthKey() { return 'tok'; },
      getUrl(opts) {
        assert.equal(opts.autoConnect, true);
        assert.equal(opts.viewOnly, false);
        assert.equal(opts.resize, 'scale');
        return 'https://vnc.e2b.dev/vnc.html?autoconnect=true&resize=scale&password=tok';
      },
    },
    async setTimeout(ms) { timeouts.push(ms); },
    async write(text, opts) { written.push({ text, opts }); },
    async press(key) { pressed.push(key); },
    async pause() { paused = true; },
    async kill() { killed = true; },
  };

  const fakeSandboxApi = {
    async create(opts) {
      createOpts = opts;
      return fakeDesktop;
    },
    async connect() {
      return fakeDesktop;
    },
  };

  const res = await createE2BCleanChromeSession({
    startUrl: 'https://accounts.google.com',
    env,
    sandboxApi: fakeSandboxApi,
  });

  assert.equal(res.ok, true);
  assert.deepEqual(createOpts.resolution, [540, 960]);
  assert.equal(createOpts.timeoutMs, 900_000);
  assert.deepEqual(createOpts.lifecycle, { onTimeout: 'pause' });
  assert.deepEqual(createOpts.network, { allowPublicTraffic: true });

  const chromeCmd = ranCommands.find((c) => c.cmd.includes('google-chrome'));
  assert.ok(chromeCmd, 'expected google-chrome launch command');
  assert.equal(chromeCmd.opts?.background, true);
  assert.ok(chromeCmd.cmd.includes('nohup google-chrome'));
  assert.ok(chromeCmd.cmd.includes('--user-data-dir=/home/user/mimore_profile'));
  assert.ok(chromeCmd.cmd.includes('--password-store=basic'));
  assert.ok(chromeCmd.cmd.includes('--window-size=540,960'));
  assert.ok(chromeCmd.cmd.includes('>/dev/null 2>&1 &'));
  assert.ok(!ranCommands.some((c) => c.cmd.includes('apt-get')), 'must never run apt-get');
  assert.ok(
    ranCommands.some((c) => c.cmd.includes('SingletonLock') && c.cmd.includes('SingletonSocket') && c.cmd.includes('SingletonCookie')),
    'must clean Chrome lock files before launch',
  );

  const url = new URL(res.live_url);
  assert.equal(url.searchParams.get('reconnect'), 'true');
  assert.equal(url.searchParams.get('reconnect_delay'), '1000');

  const ka = await keepAliveE2BSandbox('sbx_fast_1', { env, sandboxApi: fakeSandboxApi });
  assert.equal(ka.ok, true);
  assert.equal(timeouts.at(-1), 900_000);

  const inp = await typeInE2BSession('sbx_fast_1', {
    text: 'secret-pass',
    key: 'Return',
    env,
    sandboxApi: fakeSandboxApi,
  });
  assert.equal(inp.ok, true);
  assert.deepEqual(written, [{ text: 'secret-pass', opts: { chunkSize: 50, delayInMs: 15 } }]);
  assert.deepEqual(pressed, ['Return']);

  const saved = await saveE2BProfileArchive('sbx_fast_1', {
    env,
    sandboxApi: fakeSandboxApi,
    waitFlushMs: 0,
    extractStorageState: false,
  });
  assert.equal(saved.ok, true);
  assert.ok(timeouts.includes(300_000), 'save must extend timeout first');
  assert.equal(paused, true, 'save must pause sandbox when supported');
  assert.equal(saved.paused, true);
  assert.equal(killed, false);
});

test('shouldUseSavedE2BProfile routes authenticated domains and account tasks to E2B', () => {
  assert.equal(shouldUseSavedE2BProfile('Best budget phones under 25000'), false);
  assert.equal(shouldUseSavedE2BProfile('Open mail', 'https://mail.google.com/mail/u/0/#inbox'), true);
  assert.equal(shouldUseSavedE2BProfile('Check doc', 'https://docs.google.com/document/d/123'), true);
  assert.equal(shouldUseSavedE2BProfile('Check calendar', 'https://calendar.google.com'), true);
  assert.equal(shouldUseSavedE2BProfile('Open repo', 'https://github.com/akshitonmars/MIMORE'), true);
  assert.equal(shouldUseSavedE2BProfile('Read my latest unread Gmail emails'), true);
  assert.equal(shouldUseSavedE2BProfile('Check my GitHub pull requests'), true);
  assert.equal(inferAuthenticatedSeedUrl('Read my latest unread Gmail emails'), 'https://mail.google.com/mail/u/0/#inbox');
  assert.equal(inferAuthenticatedSeedUrl('What is on my Google Calendar today?'), 'https://calendar.google.com');
  assert.equal(inferAuthenticatedSeedUrl('Check my GitHub pull requests'), 'https://github.com');
  assert.equal(inferAuthenticatedSeedUrl('Best phones under 20k'), '');
});

test('createE2BDeskSession resumes paused VM with --password-store=basic, CDP 9222, lock cleanup, and pauses without killing', async () => {
  const commands = [];
  const writtenFiles = [];
  let connectedId = '';
  let createdFresh = false;
  let paused = false;
  let killed = false;

  const makeFakeDesktop = (id, { staleStream = false } = {}) => {
    let streamStarted = false;
    let streamAttempt = 0;
    return {
      sandboxId: id,
      commands: {
        async run(cmd) {
          commands.push(cmd);
          if (cmd.includes('/json/version')) return { stdout: 'READY\n' };
          return { stdout: '', disconnect: async () => {} };
        },
      },
      files: {
        async write(path, content) { writtenFiles.push({ path, content }); },
        async read() { return Buffer.from('tar-bytes'); },
      },
      stream: {
        async start() {
          streamAttempt += 1;
          if (staleStream && streamAttempt === 1) throw new Error('Stream is already running');
          streamStarted = true;
        },
        getAuthKey() {
          if (!streamStarted) throw new Error('Unable to retrieve stream auth key, check if requireAuth is enabled');
          return 'desk_auth';
        },
        getUrl(opts) {
          return `https://vnc.e2b.dev/vnc.html?password=${opts.authKey}&view_only=${opts.viewOnly}`;
        },
      },
      async setTimeout() {},
      async pause() { paused = true; },
      async kill() { killed = true; },
    };
  };

  const fakeSandboxApi = {
    async connect(id) {
      connectedId = id;
      if (id === 'sbx_expired') throw new Error('sandbox not found');
      return makeFakeDesktop(id, { staleStream: true });
    },
    async create() {
      createdFresh = true;
      return makeFakeDesktop('sbx_fresh_99');
    },
  };

  // Warm resume path
  const resumed = await createE2BDeskSession({
    pausedSandboxId: 'sbx_paused_42',
    startUrl: 'https://mail.google.com',
    env,
    sandboxApi: fakeSandboxApi,
  });
  assert.equal(resumed.ok, true);
  assert.equal(resumed.provider, 'e2b');
  assert.equal(resumed.profile_restored, true);
  assert.equal(resumed.resumed_from_paused, true);
  assert.equal(connectedId, 'sbx_paused_42');
  assert.equal(createdFresh, false);
  assert.equal(resumed.cdp_endpoint, 'http://127.0.0.1:9222');
  assert.ok(resumed.live_url.includes('password=desk_auth'));
  assert.ok(commands.some((c) => c.includes('SingletonLock')));
  assert.ok(commands.some((c) => c.includes('--password-store=basic') && c.includes('--remote-debugging-port=9222')));
  assert.ok(commands.some((c) => c.includes('/home/user/mimore_cdp.py')));

  const pausedRes = await pauseE2BSandbox('sbx_paused_42', { env, sandboxApi: fakeSandboxApi });
  assert.equal(pausedRes.paused, true);
  assert.equal(paused, true);
  assert.equal(killed, false);

  // Expired VM fallback path unpacks decrypted profile archive onto a fresh VM
  const fallback = await createE2BDeskSession({
    pausedSandboxId: 'sbx_expired',
    archiveBuffer: Buffer.from('fake-tar-gz'),
    startUrl: 'https://docs.google.com',
    env,
    sandboxApi: fakeSandboxApi,
  });
  assert.equal(fallback.ok, true);
  assert.equal(createdFresh, true);
  assert.equal(fallback.session_id, 'sbx_fresh_99');
  assert.equal(fallback.profile_restored, true);
  assert.equal(fallback.resumed_from_paused, false);
  assert.ok(writtenFiles.some((f) => f.path === '/home/user/mimore_profile_restore.tar.gz'));
  assert.ok(commands.some((c) => c.includes('tar -xzf /home/user/mimore_profile_restore.tar.gz -C /home/user/mimore_profile')));
});
