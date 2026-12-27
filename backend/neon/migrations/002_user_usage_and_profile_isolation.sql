-- Mimore Neon migration 002
-- Server-authoritative user_usage ledger and Firebase UID profile mapping.
-- Safe to run multiple times (idempotent).

-- 1. Track raw Firebase UID alongside deterministic UUID primary key for auditability.
ALTER TABLE public.profiles
  ADD COLUMN IF NOT EXISTS firebase_uid text;

CREATE UNIQUE INDEX IF NOT EXISTS idx_profiles_firebase_uid
  ON public.profiles (firebase_uid)
  WHERE firebase_uid IS NOT NULL;

-- 2. Authoritative per-(user_id, period_key) usage summary table.
--    period_key is the user's local calendar date (YYYY-MM-DD).
CREATE TABLE IF NOT EXISTS public.user_usage (
  user_id uuid NOT NULL,
  period_key text NOT NULL,
  used integer NOT NULL DEFAULT 0 CHECK (used >= 0),
  limit_val integer NOT NULL DEFAULT 10 CHECK (limit_val >= 1),
  tier text NOT NULL DEFAULT 'free' CHECK (tier IN ('free', 'pro')),
  resets_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, period_key)
);

CREATE INDEX IF NOT EXISTS idx_user_usage_updated_at
  ON public.user_usage (updated_at DESC);

-- Backfill existing task_usage_events into user_usage (idempotent).
INSERT INTO public.user_usage (user_id, period_key, used, limit_val, tier, resets_at, updated_at)
SELECT
  e.user_id,
  to_char(e.local_date, 'YYYY-MM-DD') AS period_key,
  COUNT(*)::integer AS used,
  CASE WHEN COALESCE(p.plan, 'free') = 'pro' THEN 30 ELSE 10 END AS limit_val,
  CASE WHEN COALESCE(p.plan, 'free') = 'pro' THEN 'pro' ELSE 'free' END AS tier,
  ((e.local_date + 1)::timestamp AT TIME ZONE COALESCE(NULLIF(MAX(e.timezone), ''), 'UTC')) AS resets_at,
  now()
FROM public.task_usage_events e
LEFT JOIN public.profiles p ON p.id = e.user_id
GROUP BY e.user_id, e.local_date, p.plan
ON CONFLICT (user_id, period_key) DO UPDATE
  SET used = GREATEST(public.user_usage.used, EXCLUDED.used),
      limit_val = EXCLUDED.limit_val,
      tier = EXCLUDED.tier,
      updated_at = now();

-- 3. Upgrade reserve_task_slot() so it atomically updates BOTH task_usage_events
--    AND user_usage inside the same per-user advisory lock transaction.
CREATE OR REPLACE FUNCTION public.reserve_task_slot(
  p_user_id uuid,
  p_client_request_id text,
  p_timezone text DEFAULT 'UTC',
  p_goal_preview text DEFAULT '',
  p_hourly_limit integer DEFAULT 3,
  p_daily_limit integer DEFAULT 10,
  p_max_steps integer DEFAULT 15
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_now timestamptz := now();
  v_tz text := COALESCE(NULLIF(trim(p_timezone), ''), 'UTC');
  v_local_date date;
  v_period_key text;
  v_next_midnight timestamptz;
  v_tier text := CASE WHEN p_daily_limit >= 30 THEN 'pro' ELSE 'free' END;
  v_existing public.task_usage_events%rowtype;
  v_hourly_count integer;
  v_oldest_in_hour timestamptz;
  v_daily_count integer;
  v_inserted public.task_usage_events%rowtype;
BEGIN
  BEGIN
    v_local_date := (v_now AT TIME ZONE v_tz)::date;
    v_next_midnight := ((v_local_date + 1)::timestamp AT TIME ZONE v_tz);
  EXCEPTION WHEN others THEN
    v_tz := 'UTC';
    v_local_date := (v_now AT TIME ZONE 'UTC')::date;
    v_next_midnight := ((v_local_date + 1)::timestamp AT TIME ZONE 'UTC');
  END;
  v_period_key := to_char(v_local_date, 'YYYY-MM-DD');

  IF p_user_id IS NULL OR COALESCE(trim(p_client_request_id), '') = '' THEN
    RAISE EXCEPTION 'user_id and client_request_id are required';
  END IF;
  IF p_hourly_limit < 1 OR p_daily_limit < 1 OR p_max_steps < 1 OR p_max_steps > 30 THEN
    RAISE EXCEPTION 'Invalid usage limits';
  END IF;

  PERFORM pg_advisory_xact_lock(hashtext(p_user_id::text));

  SELECT * INTO v_existing
  FROM public.task_usage_events
  WHERE client_request_id = p_client_request_id AND user_id = p_user_id;
  IF FOUND THEN
    SELECT count(*) INTO v_daily_count
    FROM public.task_usage_events
    WHERE user_id = p_user_id AND local_date = v_local_date;
    SELECT count(*), min(started_at)
    INTO v_hourly_count, v_oldest_in_hour
    FROM public.task_usage_events
    WHERE user_id = p_user_id AND started_at > (v_now - interval '60 minutes');
    RETURN jsonb_build_object(
      'allowed', true, 'duplicate', true, 'event_id', v_existing.id,
      'client_request_id', v_existing.client_request_id,
      'hourly_used', v_hourly_count, 'hourly_limit', p_hourly_limit,
      'daily_used', v_daily_count, 'daily_limit', p_daily_limit,
      'used', v_daily_count, 'limit', p_daily_limit,
      'remaining', GREATEST(0, p_daily_limit - v_daily_count),
      'tier', v_tier, 'max_steps', v_existing.max_steps,
      'resets_at', v_next_midnight, 'reset_at', v_next_midnight
    );
  END IF;

  SELECT count(*) INTO v_daily_count
  FROM public.task_usage_events
  WHERE user_id = p_user_id AND local_date = v_local_date;
  IF v_daily_count >= p_daily_limit THEN
    INSERT INTO public.user_usage (user_id, period_key, used, limit_val, tier, resets_at, updated_at)
    VALUES (p_user_id, v_period_key, v_daily_count, p_daily_limit, v_tier, v_next_midnight, v_now)
    ON CONFLICT (user_id, period_key) DO UPDATE
      SET used = GREATEST(public.user_usage.used, EXCLUDED.used),
          limit_val = EXCLUDED.limit_val,
          tier = EXCLUDED.tier,
          resets_at = EXCLUDED.resets_at,
          updated_at = v_now;
    RETURN jsonb_build_object(
      'allowed', false, 'code', 'QUOTA_EXCEEDED', 'reason', 'daily_limit',
      'daily_used', v_daily_count, 'daily_limit', p_daily_limit,
      'used', v_daily_count, 'limit', p_daily_limit, 'remaining', 0,
      'tier', v_tier, 'hourly_limit', p_hourly_limit,
      'resets_at', v_next_midnight, 'reset_at', v_next_midnight
    );
  END IF;

  SELECT count(*), min(started_at)
  INTO v_hourly_count, v_oldest_in_hour
  FROM public.task_usage_events
  WHERE user_id = p_user_id AND started_at > (v_now - interval '60 minutes');
  IF v_hourly_count >= p_hourly_limit THEN
    RETURN jsonb_build_object(
      'allowed', false, 'code', 'QUOTA_EXCEEDED', 'reason', 'hourly_limit',
      'hourly_used', v_hourly_count, 'hourly_limit', p_hourly_limit,
      'daily_used', v_daily_count, 'daily_limit', p_daily_limit,
      'used', v_daily_count, 'limit', p_daily_limit,
      'remaining', GREATEST(0, p_daily_limit - v_daily_count),
      'tier', v_tier,
      'next_eligible_at', v_oldest_in_hour + interval '60 minutes',
      'resets_at', v_next_midnight, 'reset_at', v_next_midnight
    );
  END IF;

  INSERT INTO public.task_usage_events(
    user_id, client_request_id, goal_preview, local_date, timezone, status, max_steps, started_at
  )
  VALUES (
    p_user_id, p_client_request_id, left(COALESCE(p_goal_preview, ''), 120),
    v_local_date, v_tz, 'running', p_max_steps, v_now
  )
  RETURNING * INTO v_inserted;

  INSERT INTO public.user_usage (user_id, period_key, used, limit_val, tier, resets_at, updated_at)
  VALUES (p_user_id, v_period_key, v_daily_count + 1, p_daily_limit, v_tier, v_next_midnight, v_now)
  ON CONFLICT (user_id, period_key) DO UPDATE
    SET used = GREATEST(public.user_usage.used + 1, EXCLUDED.used),
        limit_val = EXCLUDED.limit_val,
        tier = EXCLUDED.tier,
        resets_at = EXCLUDED.resets_at,
        updated_at = v_now;

  RETURN jsonb_build_object(
    'allowed', true, 'duplicate', false, 'event_id', v_inserted.id,
    'client_request_id', v_inserted.client_request_id,
    'hourly_used', v_hourly_count + 1, 'hourly_limit', p_hourly_limit,
    'daily_used', v_daily_count + 1, 'daily_limit', p_daily_limit,
    'used', v_daily_count + 1, 'limit', p_daily_limit,
    'remaining', GREATEST(0, p_daily_limit - (v_daily_count + 1)),
    'tier', v_tier, 'max_steps', v_inserted.max_steps,
    'next_eligible_at', CASE WHEN v_hourly_count + 1 >= p_hourly_limit
      THEN v_now + interval '60 minutes' ELSE NULL END,
    'resets_at', v_next_midnight, 'reset_at', v_next_midnight
  );
END;
$$;

REVOKE ALL ON FUNCTION public.reserve_task_slot(uuid,text,text,text,integer,integer,integer)
FROM PUBLIC;
