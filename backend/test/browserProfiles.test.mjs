import test from 'node:test';
import assert from 'node:assert/strict';
import {
  handleCreateBrowserProfileSession,
  handleDeleteBrowserProfile,
  handleGetBrowserProfile,
  handleSaveBrowserProfile,
  sanitizeProfileId,
} from '../api/v1/_lib/browserProfiles.js';
import {
  classifyIrreversibleWebAction,
  IRREVERSIBLE_ACTION_GUARDRAIL_NOTE,
  PERSISTENT_PROFILE_ACTIVE_NOTE,
  shouldPersistBrowserProfile,
} from '../api/v1/_lib/deskEngine.js';
import { createSteelLiveSession } from '../api/v1/_lib/steelBrowser.js';

function createMockSql() {
  const rows = new Map();
  const sql = async (strings, ...values) => {
    const q = strings.join(' ').replace(/\s+/g, ' ').trim();
    if (/CREATE TABLE/i.test(q)) return [];
    if (/SELECT owner_uid/i.test(q)) {
      const uid = String(values[0]);
      const r = rows.get(uid);
      return r ? [r] : [];
    }
    if (/INSERT INTO public\.user_browser_profiles/i.test(q)) {
      const uid = String(values[0]);
      const steel_profile_id = String(values[1] || '');
      const status = String(values[2] || 'none');
      const account_hint = String(values[3] || 'Google & saved sites');
      const hasLastUsedNow = /last_used_at,\s*updated_at\)\s*VALUES/i.test(q);
      const prev = rows.get(uid);
      rows.set(uid, {
        owner_uid: uid,
        steel_profile_id,
        status,
        account_hint,
        last_used_at: hasLastUsedNow ? new Date().toISOString() : (prev?.last_used_at || null),
        updated_at: new Date().toISOString(),
      });
      return [];
    }
    if (/UPDATE public\.user_browser_profiles SET last_used_at/i.test(q)) {
      const uid = String(values[0]);
      const prev = rows.get(uid);
      if (prev) prev.last_used_at = new Date().toISOString();
      return [];
    }
    if (/DELETE FROM public\.user_browser_profiles/i.test(q)) {
      rows.delete(String(values[0]));
      return [];
    }
    // desk_live_sessions stubs
    if (/FROM public\.desk_live_sessions/i.test(q)) return [];
    return [];
  };
  sql._rows = rows;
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
const env = { STEEL_API_KEY: 'sk_test_steel' };

test('sanitizeProfileId validates safe Steel UUIDs/ids', () => {
  assert.equal(sanitizeProfileId('prof_abc-123'), 'prof_abc-123');
  assert.equal(sanitizeProfileId('bad/id?x=1'), '');
  assert.equal(sanitizeProfileId(''), '');
});

test('shouldPersistBrowserProfile flags login prompts and defaults research runs to false', () => {
  assert.equal(shouldPersistBrowserProfile('Best budget phones under 25000 in India'), false);
  assert.equal(shouldPersistBrowserProfile('Compare MacBook Air vs Dell XPS'), false);
  assert.equal(shouldPersistBrowserProfile('Sign in to my Amazon account'), true);
  assert.equal(shouldPersistBrowserProfile('Please log in with Continue with Google'), true);
  assert.equal(shouldPersistBrowserProfile('Check my account orders'), true);
  assert.ok(PERSISTENT_PROFILE_ACTIVE_NOTE.includes('PERSISTENT_PROFILE_ACTIVE'));
  assert.ok(PERSISTENT_PROFILE_ACTIVE_NOTE.includes('Continue with Google'));
  assert.ok(PERSISTENT_PROFILE_ACTIVE_NOTE.includes('This browser may not be secure'));
  assert.ok(IRREVERSIBLE_ACTION_GUARDRAIL_NOTE.includes('APPROVAL_GUARDRAIL'));
});

test('classifyIrreversibleWebAction blocks irreversible buttons and ignores benign reads', () => {
  assert.equal(classifyIrreversibleWebAction('Compare specs', 'https://example.com'), null);
  assert.equal(classifyIrreversibleWebAction('View pricing', 'https://example.com'), null);
  const send = classifyIrreversibleWebAction('Send email', 'https://mail.google.com/mail/u/0/#inbox');
  assert.ok(send);
  assert.equal(send.domain, 'mail.google.com');
  assert.equal(send.action_title, 'Send email on mail.google.com');
  assert.ok(classifyIrreversibleWebAction('Place order', 'https://amazon.in/checkout'));
  assert.ok(classifyIrreversibleWebAction('Delete repository', 'https://github.com/u/r'));
  assert.ok(classifyIrreversibleWebAction('Publish post', 'https://notion.so/page'));
});

test('GET /browser-profile returns none, ready, and auto-clears on Steel 404', async () => {
  const sql = createMockSql();

  const resNone = mockRes();
  await handleGetBrowserProfile(
    { method: 'GET', headers: {} },
    resNone,
    { env, sql, verifyUserFn: verifyUserOk, verifyClientFn: verifyClientOk },
  );
  assert.equal(resNone.statusCode, 200);
  assert.equal(resNone.body.connected, false);
  assert.equal(resNone.body.status, 'none');

  // Seed ready profile
  sql._rows.set(UID, {
    owner_uid: UID,
    steel_profile_id: 'prof_12345',
    status: 'ready',
    account_hint: 'Google & saved sites',
    last_used_at: '2026-12-01T00:00:00.000Z',
    updated_at: '2026-12-01T00:00:00.000Z',
  });

  const resReady = mockRes();
  await handleGetBrowserProfile(
    { method: 'GET', headers: {} },
    resReady,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      fetchImpl: async () => new Response(JSON.stringify({ id: 'prof_12345', status: 'READY' }), { status: 200 }),
    },
  );
  assert.equal(resReady.statusCode, 200);
  assert.equal(resReady.body.connected, true);
  assert.equal(resReady.body.status, 'ready');

  // Simulate 30-day inactivity expiry (Steel 404)
  const resExpired = mockRes();
  await handleGetBrowserProfile(
    { method: 'GET', headers: {} },
    resExpired,
    {
      env,
      sql,
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
      fetchImpl: async () => new Response('{}', { status: 404 }),
    },
  );
  assert.equal(resExpired.statusCode, 200);
  assert.equal(resExpired.body.connected, false);
  assert.equal(resExpired.body.status, 'none');
  assert.equal(sql._rows.has(UID), false);
});

test('POST session -> save -> DELETE lifecycle works end-to-end with white-label viewer URL', async () => {
  const sql = createMockSql();
  const capturedCalls = [];
  let pollCount = 0;

  const fetchImpl = async (url, init = {}) => {
    capturedCalls.push({ url, method: init.method || 'GET', body: init.body ? JSON.parse(init.body) : null });
    if (url.endsWith('/v1/sessions') && init.method === 'POST') {
      return new Response(
        JSON.stringify({
          id: 'sess_abc',
          profileId: 'prof_new_99',
          debugUrl: 'https://api.steel.dev/debug/sess_abc?token=secret',
        }),
        { status: 200 },
      );
    }
    if (url.includes('/commands')) {
      return new Response(JSON.stringify({ results: [{ ok: true }] }), { status: 200 });
    }
    if (url.includes('/release')) {
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    }
    if (url.includes('/v1/profiles/prof_new_99')) {
      pollCount += 1;
      return new Response(
        JSON.stringify({ id: 'prof_new_99', status: pollCount >= 2 ? 'READY' : 'UPLOADING' }),
        { status: 200 },
      );
    }
    return new Response('{}', { status: 404 });
  };

  // 1. Start session
  const resSess = mockRes();
  await handleCreateBrowserProfileSession(
    { method: 'POST', headers: {}, body: {} },
    resSess,
    { env, sql, fetchImpl, verifyUserFn: verifyUserOk, verifyClientFn: verifyClientOk },
  );
  assert.equal(resSess.statusCode, 200);
  assert.equal(resSess.body.session_id, 'sess_abc');
  assert.equal(resSess.body.profile_id, 'prof_new_99');
  assert.ok(resSess.body.interactive_url.includes('hideOverlay=true'));
  assert.ok(resSess.body.interactive_url.includes('hideInteractionDialog=true'));
  const createCall = capturedCalls.find((c) => c.url.endsWith('/v1/sessions'));
  assert.equal(createCall.body.persistProfile, true);
  assert.equal(createCall.body.profileId, undefined);
  assert.equal(createCall.body.blockAds, false);
  const navCall = capturedCalls.find((c) => c.url.includes('/commands'));
  assert.equal(navCall.body.commands[0].url, 'https://accounts.google.com');

  // 2. Save session (releases, marks uploading, polls until READY)
  const resSave = mockRes();
  await handleSaveBrowserProfile(
    { method: 'POST', headers: {}, body: { session_id: 'sess_abc', profile_id: 'prof_new_99' } },
    resSave,
    {
      env,
      sql,
      fetchImpl,
      pollIntervalMs: 10,
      maxWaitMs: 500,
      sleepFn: async () => {},
      verifyUserFn: verifyUserOk,
      verifyClientFn: verifyClientOk,
    },
  );
  assert.equal(resSave.statusCode, 200);
  assert.equal(resSave.body.ok, true);
  assert.equal(resSave.body.status, 'ready');
  assert.equal(pollCount, 2);
  assert.equal(sql._rows.get(UID).status, 'ready');
  assert.equal(sql._rows.get(UID).steel_profile_id, 'prof_new_99');

  // 3. Delete (unlink)
  const resDel = mockRes();
  await handleDeleteBrowserProfile(
    { method: 'DELETE', headers: {} },
    resDel,
    { env, sql, verifyUserFn: verifyUserOk, verifyClientFn: verifyClientOk },
  );
  assert.equal(resDel.statusCode, 200);
  assert.equal(resDel.body.connected, false);
  assert.equal(sql._rows.has(UID), false);
});

test('createSteelLiveSession attaches profileId, respects persistProfile, and falls back on 404/409', async () => {
  for (const errStatus of [404, 409]) {
    const calls = [];
    let expiredCalled = false;
    let usedCalled = false;
    const out = await createSteelLiveSession({
      env,
      ownerUserId: UID,
      profileId: 'prof_stale',
      persistProfile: false,
      onProfileExpired: async () => { expiredCalled = true; },
      onProfileUsed: async () => { usedCalled = true; },
      fetchImpl: async (_url, init) => {
        const parsed = JSON.parse(init.body);
        calls.push(parsed);
        if (parsed.profileId) {
          return new Response('{}', { status: errStatus });
        }
        return new Response(
          JSON.stringify({ id: `sess_fb_${errStatus}`, debugUrl: 'https://api.steel.dev/debug/x' }),
          { status: 200 },
        );
      },
    });
    assert.equal(out.ok, true);
    assert.equal(calls.length, 2);
    assert.equal(calls[0].profileId, 'prof_stale');
    assert.equal(calls[0].persistProfile, false);
    assert.equal(calls[1].profileId, undefined);
    assert.equal(out.profile_id_active, null);
    assert.equal(expiredCalled, errStatus === 404);
    assert.equal(usedCalled, false);
  }

  let usedProfile = '';
  const okOut = await createSteelLiveSession({
    env,
    ownerUserId: UID,
    profileId: 'prof_good',
    persistProfile: true,
    onProfileUsed: async (pid) => { usedProfile = pid; },
    fetchImpl: async (_url, init) => {
      const parsed = JSON.parse(init.body);
      assert.equal(parsed.profileId, 'prof_good');
      assert.equal(parsed.persistProfile, true);
      return new Response(
        JSON.stringify({ id: 'sess_ok', debugUrl: 'https://api.steel.dev/debug/ok' }),
        { status: 200 },
      );
    },
  });
  assert.equal(okOut.ok, true);
  assert.equal(okOut.profile_id_active, 'prof_good');
  assert.equal(okOut.persist_profile, true);
  assert.equal(usedProfile, 'prof_good');
});
