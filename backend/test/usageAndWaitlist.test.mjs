import test from 'node:test';
import assert from 'node:assert/strict';
import {
  FREE_PLAN_LIMITS,
  PRO_PLAN_LIMITS,
  ROLLING_HOUR_MS,
  buildDailyHistory,
  checkReservationAllowed,
  computeNextLocalMidnightMs,
  evaluateUsageSnapshot,
  formatLocalDate,
  sanitizeAvatarUrl,
  toFlatUsageSummary,
} from '../api/v1/_lib/usagePolicy.js';
import { extractBearerToken, firebaseUidToUuid, getNeonConfig, verifyNeonUser } from '../api/v1/_lib/neon.js';

test('Free and Pro plans expose the current task, daily, and step limits', () => {
  assert.equal(FREE_PLAN_LIMITS.hourlyLimit, 3);
  assert.equal(FREE_PLAN_LIMITS.dailyLimit, 10);
  assert.equal(FREE_PLAN_LIMITS.maxStepsPerTask, 15);
  assert.equal(PRO_PLAN_LIMITS.hourlyLimit, 5);
  assert.equal(PRO_PLAN_LIMITS.dailyLimit, 30);
  assert.equal(PRO_PLAN_LIMITS.maxStepsPerTask, 30);
});

test('rolling 60-minute window blocks a fourth Free task and reports the next eligible time', () => {
  const nowMs = Date.parse('2026-12-19T10:30:00.000Z');
  const firstStart = nowMs - 20 * 60 * 1000;
  const decision = checkReservationAllowed({
    events: [0, 1, 2].map((idx) => ({ client_request_id: `req-${idx}`, startedMs: firstStart + idx * 1000, local_date: '2026-12-19', status: 'completed' })),
    clientRequestId: 'req-4',
    nowMs,
    timeZone: 'UTC',
  });
  assert.equal(decision.allowed, false);
  assert.equal(decision.reason, 'hourly_limit');
  assert.equal(Date.parse(decision.snapshot.nextEligibleAt), firstStart + ROLLING_HOUR_MS);
});

test('daily limit uses the supplied local timezone and excludes failed events', () => {
  const nowMs = Date.parse('2026-12-19T18:00:00.000Z');
  const events = [0, 2, 4, 6, 8, 10, 12, 14, 16, 18].map((hrsAgo, idx) => ({
    client_request_id: `req-${idx}`,
    startedMs: nowMs - hrsAgo * 60 * 60 * 1000 - 70 * 60 * 1000,
    local_date: formatLocalDate(nowMs, 'Asia/Kolkata'),
    status: 'completed',
  }));
  // Add a failed attempt — must NOT count against daily quota.
  events.push({
    client_request_id: 'req-failed',
    startedMs: nowMs - 80 * 60 * 1000,
    local_date: formatLocalDate(nowMs, 'Asia/Kolkata'),
    status: 'failed',
  });
  const decision = checkReservationAllowed({ events, clientRequestId: 'req-11', nowMs, timeZone: 'Asia/Kolkata' });
  assert.equal(decision.allowed, false);
  assert.equal(decision.reason, 'daily_limit');
  assert.equal(decision.snapshot.dailyUsed, 10);
  assert.equal(new Date(computeNextLocalMidnightMs(nowMs, 'Asia/Kolkata')).toISOString(), '2026-12-19T18:30:00.000Z');
});

test('duplicate clientRequestId is idempotent', () => {
  const nowMs = Date.parse('2026-12-19T12:00:00.000Z');
  const decision = checkReservationAllowed({
    events: [{ client_request_id: 'dup-key-1', startedMs: nowMs - 5 * 60 * 1000, local_date: '2026-12-19', status: 'running' }],
    clientRequestId: 'dup-key-1',
    nowMs,
    timeZone: 'UTC',
  });
  assert.equal(decision.allowed, true);
  assert.equal(decision.duplicate, true);
});

test('usage snapshot separates successful and failed task counts', () => {
  const nowMs = Date.parse('2026-12-19T15:00:00.000Z');
  const snapshot = evaluateUsageSnapshot({
    events: [
      { startedMs: nowMs - 3 * 3600 * 1000, local_date: '2026-12-19', status: 'completed' },
      { startedMs: nowMs - 2 * 3600 * 1000, local_date: '2026-12-19', status: 'failed' },
      { startedMs: nowMs - 10 * 60 * 1000, local_date: '2026-12-19', status: 'running' },
      { startedMs: nowMs - 20 * 60 * 1000, local_date: '2026-12-19', status: 'running' },
      { startedMs: nowMs - 30 * 60 * 1000, local_date: '2026-12-19', status: 'running' },
    ],
    nowMs,
    timeZone: 'UTC',
  });
  assert.equal(snapshot.dailyUsed, 4);
  assert.equal(snapshot.dailyRemaining, 6);
  assert.equal(snapshot.completedTasks, 1);
  assert.equal(snapshot.failedTasks, 1);
  assert.equal(snapshot.limitReason, 'hourly_limit');
});

test('Firebase Auth config reports missing backend settings honestly', async () => {
  const cfg = getNeonConfig({});
  assert.equal(cfg.configured, false);
  const auth = await verifyNeonUser({ headers: {} }, {});
  assert.equal(auth.ok, false);
  assert.equal(auth.configured, false);
  assert.equal(auth.status, 503);
  assert.equal(extractBearerToken({ headers: { authorization: 'Bearer abc.def' } }), 'abc.def');
});


test('Firebase UIDs map to stable UUID database identities', () => {
  const first = firebaseUidToUuid('firebase-user-123');
  assert.equal(first, firebaseUidToUuid('firebase-user-123'));
  assert.notEqual(first, firebaseUidToUuid('firebase-user-456'));
  assert.match(first, /^[0-9a-f]{8}-[0-9a-f]{4}-5[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
});

test('toFlatUsageSummary exposes canonical server-authoritative fields', () => {
  const nowMs = Date.parse('2026-12-19T12:00:00.000Z');
  const snapshot = evaluateUsageSnapshot({
    events: [{ startedMs: nowMs - 60_000, local_date: '2026-12-19', status: 'completed', steps_used: 4 }],
    nowMs,
    timeZone: 'UTC',
  });
  const flat = toFlatUsageSummary({ uid: 'fb-uid-1', serverUserId: 'uuid-1', snapshot });
  assert.equal(flat.uid, 'fb-uid-1');
  assert.equal(flat.used, 1);
  assert.equal(flat.limit, 10);
  assert.equal(flat.remaining, 9);
  assert.equal(flat.tier, 'free');
  assert.ok(flat.resets_at);
  const hist = buildDailyHistory([
    { local_date: '2026-12-19', status: 'completed', steps_used: 4 },
    { local_date: '2026-12-19', status: 'failed', steps_used: 2 },
  ], 'UTC');
  assert.equal(hist[0].tasks, 2);
  assert.equal(hist[0].completed, 1);
  assert.equal(hist[0].failed, 1);
  assert.equal(hist[0].steps, 6);
});

test('sanitizeAvatarUrl rejects blanks, literal null, and non-http schemes', () => {
  assert.equal(sanitizeAvatarUrl(''), null);
  assert.equal(sanitizeAvatarUrl('   '), null);
  assert.equal(sanitizeAvatarUrl('null'), null);
  assert.equal(sanitizeAvatarUrl('undefined'), null);
  assert.equal(sanitizeAvatarUrl('javascript:alert(1)'), null);
  assert.equal(sanitizeAvatarUrl('content://local/pic.png'), null);
  assert.equal(
    sanitizeAvatarUrl(' https://lh3.googleusercontent.com/a/avatar123 '),
    'https://lh3.googleusercontent.com/a/avatar123',
  );
});

test('evaluateUsageSnapshot and buildDailyHistory handle Postgres Date objects safely', () => {
  const nowMs = Date.parse('2026-12-27T10:30:00.000Z');
  const events = [
    {
      local_date: new Date('2026-12-27T00:00:00.000Z'),
      started_at: new Date('2026-12-27T10:15:00.000Z'),
      status: 'completed',
      steps_used: 3,
    },
  ];
  const snapshot = evaluateUsageSnapshot({ events, nowMs, timeZone: 'Asia/Kolkata' });
  assert.equal(snapshot.dailyUsed, 1);
  assert.equal(snapshot.monthlyTasks, 1);
  assert.equal(snapshot.completedTasks, 1);

  const hist = buildDailyHistory(events, 'Asia/Kolkata');
  assert.equal(hist.length, 1);
  assert.equal(hist[0].date, '2026-12-27');
  assert.equal(hist[0].tasks, 1);
});
