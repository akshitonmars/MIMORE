export const ROLLING_HOUR_MS = 60 * 60 * 1000;

export const FREE_PLAN_LIMITS = {
  plan: 'free',
  hourlyLimit: 3,
  dailyLimit: 10,
  maxStepsPerTask: 15,
};

export const PRO_PLAN_LIMITS = {
  plan: 'pro',
  hourlyLimit: 5,
  dailyLimit: 30,
  maxStepsPerTask: 30,
  available: true,
};

export function limitsForPlan(plan) {
  return String(plan || '').toLowerCase() === 'pro' ? PRO_PLAN_LIMITS : FREE_PLAN_LIMITS;
}

export function normalizeTimezone(tz) {
  const candidate = String(tz || '').trim() || 'UTC';
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: candidate });
    return candidate;
  } catch {
    return 'UTC';
  }
}

export function formatLocalDate(timestampMs, timeZone) {
  const tz = normalizeTimezone(timeZone);
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: tz,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(new Date(timestampMs));
  const year = parts.find((p) => p.type === 'year')?.value;
  const month = parts.find((p) => p.type === 'month')?.value;
  const day = parts.find((p) => p.type === 'day')?.value;
  return `${year}-${month}-${day}`;
}

/**
 * Computes the UTC epoch ms corresponding to the next local midnight in `timeZone`.
 */
export function computeNextLocalMidnightMs(nowMs, timeZone) {
  const tz = normalizeTimezone(timeZone);
  const todayStr = formatLocalDate(nowMs, tz);
  // Step forward in 15-minute increments up to 27 hours to safely handle DST transitions.
  const stepMs = 15 * 60 * 1000;
  let probe = nowMs + stepMs;
  const limit = nowMs + 27 * 60 * 60 * 1000;
  while (probe <= limit) {
    if (formatLocalDate(probe, tz) !== todayStr) {
      // Binary refine to the exact minute.
      let lo = probe - stepMs;
      let hi = probe;
      while (hi - lo > 60 * 1000) {
        const mid = Math.floor((lo + hi) / 2);
        if (formatLocalDate(mid, tz) === todayStr) {
          lo = mid;
        } else {
          hi = mid;
        }
      }
      return Math.ceil(hi / 60000) * 60000;
    }
    probe += stepMs;
  }
  return nowMs + 24 * 60 * 60 * 1000;
}

function normalizeEpochMs(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (value instanceof Date) {
    const ms = value.getTime();
    return Number.isFinite(ms) ? ms : NaN;
  }
  if (typeof value === 'string' && value.trim()) {
    return Date.parse(value);
  }
  return NaN;
}

function normalizeLocalDateString(value, startedMs, tz) {
  if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}/.test(value.trim())) {
    return value.trim().slice(0, 10);
  }
  if (value instanceof Date && Number.isFinite(value.getTime())) {
    return value.toISOString().slice(0, 10);
  }
  return Number.isFinite(startedMs) ? formatLocalDate(startedMs, tz) : '';
}

export function evaluateUsageSnapshot({
  events = [],
  nowMs = Date.now(),
  timeZone = 'UTC',
  limits = FREE_PLAN_LIMITS,
}) {
  const tz = normalizeTimezone(timeZone);
  const today = formatLocalDate(nowMs, tz);
  const hourAgoMs = nowMs - ROLLING_HOUR_MS;
  const dailyResetAtMs = computeNextLocalMidnightMs(nowMs, tz);

  const normalized = events.map((ev) => {
    const startedMs = typeof ev.startedMs === 'number'
      ? ev.startedMs
      : normalizeEpochMs(ev.started_at);
    return {
      ...ev,
      startedMs,
      localDate: normalizeLocalDateString(ev.local_date, startedMs, tz),
    };
  }).filter((ev) => Number.isFinite(ev.startedMs));

  // Only billable (non-failed, non-cancelled) events consume daily and hourly quota credits.
  const billableEvents = normalized.filter((ev) => ev.status !== 'failed' && ev.status !== 'cancelled');
  const todayEvents = billableEvents.filter((ev) => ev.localDate === today || formatLocalDate(ev.startedMs, tz) === today);
  const rollingHourEvents = billableEvents
    .filter((ev) => ev.startedMs > hourAgoMs && ev.startedMs <= nowMs)
    .sort((a, b) => a.startedMs - b.startedMs);

  const dailyUsed = todayEvents.length;
  const dailyRemaining = Math.max(0, limits.dailyLimit - dailyUsed);
  const hourlyUsed = rollingHourEvents.length;
  const hourlyRemaining = Math.max(0, limits.hourlyLimit - hourlyUsed);

  let nextEligibleAtMs = null;
  if (dailyUsed >= limits.dailyLimit) {
    nextEligibleAtMs = dailyResetAtMs;
  } else if (hourlyUsed >= limits.hourlyLimit && rollingHourEvents.length > 0) {
    nextEligibleAtMs = rollingHourEvents[0].startedMs + ROLLING_HOUR_MS;
  }

  const monthPrefix = today.slice(0, 7);
  const monthlyEvents = normalized.filter((ev) => (ev.localDate || formatLocalDate(ev.startedMs, tz)).startsWith(monthPrefix));
  const completedCount = normalized.filter((ev) => ev.status === 'completed').length;
  const failedCount = normalized.filter((ev) => ev.status === 'failed' || ev.status === 'cancelled').length;
  const dailyResetAtIso = new Date(dailyResetAtMs).toISOString();
  const nextUnlockAtIso = nextEligibleAtMs ? new Date(nextEligibleAtMs).toISOString() : null;

  return {
    plan: limits.plan,
    timezone: tz,
    dailyUsed,
    dailyLimit: limits.dailyLimit,
    dailyRemaining,
    hourlyUsed,
    hourlyLimit: limits.hourlyLimit,
    hourlyRemaining,
    maxStepsPerTask: limits.maxStepsPerTask,
    dailyResetAt: dailyResetAtIso,
    daily_reset_at: dailyResetAtIso,
    nextEligibleAt: nextUnlockAtIso,
    next_unlock_at: nextUnlockAtIso,
    limitReason: dailyUsed >= limits.dailyLimit
      ? 'daily_limit'
      : hourlyUsed >= limits.hourlyLimit
        ? 'hourly_limit'
        : null,
    monthlyTasks: monthlyEvents.length,
    completedTasks: completedCount,
    failedTasks: failedCount,
  };
}

export function checkReservationAllowed({
  events = [],
  clientRequestId,
  nowMs = Date.now(),
  timeZone = 'UTC',
  limits = FREE_PLAN_LIMITS,
}) {
  const reqId = String(clientRequestId || '').trim();
  if (reqId) {
    const existing = events.find((ev) => ev.client_request_id === reqId);
    if (existing) {
      return {
        allowed: true,
        duplicate: true,
        event: existing,
        snapshot: evaluateUsageSnapshot({ events, nowMs, timeZone, limits }),
      };
    }
  }

  const snapshot = evaluateUsageSnapshot({ events, nowMs, timeZone, limits });
  if (snapshot.limitReason === 'daily_limit') {
    return {
      allowed: false,
      reason: 'daily_limit',
      message: `You've used all ${limits.dailyLimit} tasks for today. Your allowance resets at midnight.`,
      snapshot,
    };
  }
  if (snapshot.limitReason === 'hourly_limit') {
    return {
      allowed: false,
      reason: 'hourly_limit',
      message: `${limits.plan === 'pro' ? 'Pro' : 'Free'} plan allows ${limits.hourlyLimit} tasks per rolling hour. Next task opens soon.`,
      snapshot,
    };
  }
  return {
    allowed: true,
    duplicate: false,
    snapshot,
  };
}

export function toFlatUsageSummary({ uid = '', serverUserId = '', snapshot }) {
  const safe = snapshot || evaluateUsageSnapshot({ events: [] });
  return {
    uid: String(uid || ''),
    serverUserId: String(serverUserId || ''),
    used: safe.dailyUsed,
    limit: safe.dailyLimit,
    remaining: safe.dailyRemaining,
    hourlyUsed: safe.hourlyUsed,
    hourlyLimit: safe.hourlyLimit,
    hourlyRemaining: safe.hourlyRemaining,
    maxStepsPerTask: safe.maxStepsPerTask,
    tier: safe.plan,
    resets_at: safe.dailyResetAt,
    daily_reset_at: safe.dailyResetAt,
    next_eligible_at: safe.nextEligibleAt || null,
    next_unlock_at: safe.nextEligibleAt || null,
    limit_reason: safe.limitReason || null,
  };
}

export function buildDailyHistory(events = [], timeZone = 'UTC') {
  const tz = normalizeTimezone(timeZone);
  const dailyMap = new Map();
  for (const ev of events) {
    const startedMs = typeof ev.startedMs === 'number' ? ev.startedMs : normalizeEpochMs(ev.started_at);
    const key = normalizeLocalDateString(ev.local_date, startedMs, tz);
    if (!key) continue;
    const prev = dailyMap.get(key) || { date: key, tasks: 0, completed: 0, failed: 0, steps: 0 };
    prev.tasks += 1;
    if (ev.status === 'completed') prev.completed += 1;
    if (ev.status === 'failed' || ev.status === 'cancelled') prev.failed += 1;
    prev.steps += Number(ev.steps_used || 0);
    dailyMap.set(key, prev);
  }
  return Array.from(dailyMap.values())
    .sort((a, b) => b.date.localeCompare(a.date))
    .slice(0, 14);
}

export function sanitizeAvatarUrl(raw) {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.toLowerCase() === 'null' || trimmed.toLowerCase() === 'undefined') {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') return null;
    if (!parsed.hostname) return null;
    return parsed.toString();
  } catch {
    return null;
  }
}
