import test from 'node:test';
import assert from 'node:assert/strict';
import {
  FREE_PLAN_LIMITS,
  PRO_PLANNED_LIMITS,
  ROLLING_HOUR_MS,
  checkReservationAllowed,
  computeNextLocalMidnightMs,
  evaluateUsageSnapshot,
  formatLocalDate,
} from '../api/v1/_lib/usagePolicy.js';
import { extractBearerToken, getSupabaseConfig, verifySupabaseUser } from '../api/v1/_lib/supabase.js';

test('free plan limits match agreed spec (1/rolling hour, 5/day, 20 steps)', () => {
  assert.equal(FREE_PLAN_LIMITS.hourlyLimit, 1);
  assert.equal(FREE_PLAN_LIMITS.dailyLimit, 5);
  assert.equal(FREE_PLAN_LIMITS.maxStepsPerTask, 20);
  assert.equal(PRO_PLANNED_LIMITS.available, false);
  assert.equal(PRO_PLANNED_LIMITS.maxStepsPerTask, 30);
});

test('rolling 60-minute window blocks second task and reports exact next eligible time', () => {
  const nowMs = Date.parse('2026-12-19T10:30:00.000Z');
  const firstStart = nowMs - 20 * 60 * 1000; // 20 mins ago
  const events = [
    { client_request_id: 'req-1', startedMs: firstStart, local_date: '2026-12-19', status: 'completed' },
  ];

  const decision = checkReservationAllowed({
    events,
    clientRequestId: 'req-2',
    nowMs,
    timeZone: 'UTC',
  });

  assert.equal(decision.allowed, false);
  assert.equal(decision.reason, 'hourly_limit');
  assert.equal(Date.parse(decision.snapshot.nextEligibleAt), firstStart + ROLLING_HOUR_MS);
  assert.equal(decision.snapshot.dailyUsed, 1);
  assert.equal(decision.snapshot.dailyRemaining, 4);
});

test('rolling hour allows task once 60 minutes pass (not clock-hour reset)', () => {
  const nowMs = Date.parse('2026-12-19T10:05:00.000Z');
  const started61MinAgo = nowMs - 61 * 60 * 1000;
  const events = [
    { client_request_id: 'req-1', startedMs: started61MinAgo, local_date: '2026-12-19', status: 'completed' },
  ];

  const decision = checkReservationAllowed({
    events,
    clientRequestId: 'req-2',
    nowMs,
    timeZone: 'UTC',
  });

  assert.equal(decision.allowed, true);
  assert.equal(decision.duplicate, false);
});

test('daily limit of 5 blocks further tasks until local midnight reset', () => {
  const nowMs = Date.parse('2026-12-19T18:00:00.000Z'); // 23:30 IST
  const events = [0, 2, 4, 6, 8].map((hrsAgo, idx) => ({
    client_request_id: `req-${idx}`,
    startedMs: nowMs - hrsAgo * 60 * 60 * 1000 - 70 * 60 * 1000,
    local_date: formatLocalDate(nowMs, 'Asia/Kolkata'),
    status: idx === 4 ? 'failed' : 'completed',
  }));

  const decision = checkReservationAllowed({
    events,
    clientRequestId: 'req-6',
    nowMs,
    timeZone: 'Asia/Kolkata',
  });

  assert.equal(decision.allowed, false);
  assert.equal(decision.reason, 'daily_limit');
  assert.equal(decision.snapshot.dailyUsed, 5);
  assert.equal(decision.snapshot.dailyRemaining, 0);
  const expectedMidnight = computeNextLocalMidnightMs(nowMs, 'Asia/Kolkata');
  assert.equal(Date.parse(decision.snapshot.dailyResetAt), expectedMidnight);
  // IST midnight is 18:30 UTC
  assert.equal(new Date(expectedMidnight).toISOString(), '2026-12-19T18:30:00.000Z');
});

test('duplicate clientRequestId is idempotent and never double-charges', () => {
  const nowMs = Date.parse('2026-12-19T12:00:00.000Z');
  const events = [
    { client_request_id: 'dup-key-1', startedMs: nowMs - 5 * 60 * 1000, local_date: '2026-12-19', status: 'running' },
  ];

  const decision = checkReservationAllowed({
    events,
    clientRequestId: 'dup-key-1',
    nowMs,
    timeZone: 'UTC',
  });

  assert.equal(decision.allowed, true);
  assert.equal(decision.duplicate, true);
});

test('evaluateUsageSnapshot separates completed vs failed counts honestly', () => {
  const nowMs = Date.parse('2026-12-19T15:00:00.000Z');
  const snapshot = evaluateUsageSnapshot({
    events: [
      { startedMs: nowMs - 3 * 3600 * 1000, local_date: '2026-12-19', status: 'completed' },
      { startedMs: nowMs - 2 * 3600 * 1000, local_date: '2026-12-19', status: 'failed' },
      { startedMs: nowMs - 10 * 60 * 1000, local_date: '2026-12-19', status: 'running' },
    ],
    nowMs,
    timeZone: 'UTC',
  });
  assert.equal(snapshot.dailyUsed, 3);
  assert.equal(snapshot.dailyRemaining, 2);
  assert.equal(snapshot.completedTasks, 1);
  assert.equal(snapshot.failedTasks, 1);
  assert.equal(snapshot.limitReason, 'hourly_limit');
});

test('supabase helpers return honest unconfigured state without fabricating auth', async () => {
  const cfg = getSupabaseConfig({});
  assert.equal(cfg.configured, false);
  assert.equal(cfg.googleAuthConfigured, false);
  const auth = await verifySupabaseUser({ headers: {} }, {});
  assert.equal(auth.ok, false);
  assert.equal(auth.configured, false);
  assert.equal(auth.status, 503);
  assert.equal(extractBearerToken({ headers: { authorization: 'Bearer abc.def' } }), 'abc.def');
});
