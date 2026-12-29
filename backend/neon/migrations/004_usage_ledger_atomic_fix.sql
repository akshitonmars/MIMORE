-- Mimore Neon migration 004
-- Fix atomic rolling-hour enforcement and single source of truth in reserve_task_slot().
-- Excludes failed/cancelled rows from billable hourly & daily quota counts and emits
-- canonical ISO-8601 UTC timestamps (next_unlock_at, daily_reset_at).
-- Safe to run multiple times (idempotent).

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
  v_next_unlock timestamptz;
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

  -- Only billable events (status NOT IN ('failed', 'cancelled')) consume daily & rolling-hour quotas.
  SELECT count(*) INTO v_daily_count
  FROM public.task_usage_events
  WHERE user_id = p_user_id
    AND local_date = v_local_date
    AND status NOT IN ('failed', 'cancelled');

  SELECT count(*), min(started_at)
  INTO v_hourly_count, v_oldest_in_hour
  FROM public.task_usage_events
  WHERE user_id = p_user_id
    AND started_at > (v_now - interval '60 minutes')
    AND status NOT IN ('failed', 'cancelled');

  -- Idempotent return for duplicate client_request_id.
  SELECT * INTO v_existing
  FROM public.task_usage_events
  WHERE client_request_id = p_client_request_id AND user_id = p_user_id;
  IF FOUND THEN
    v_next_unlock := CASE
      WHEN v_daily_count >= p_daily_limit THEN v_next_midnight
      WHEN v_hourly_count >= p_hourly_limit AND v_oldest_in_hour IS NOT NULL THEN v_oldest_in_hour + interval '60 minutes'
      ELSE NULL
    END;
    RETURN jsonb_build_object(
      'allowed', true, 'duplicate', true, 'event_id', v_existing.id,
      'client_request_id', v_existing.client_request_id,
      'hourly_used', LEAST(v_hourly_count, p_hourly_limit), 'hourly_limit', p_hourly_limit,
      'daily_used', LEAST(v_daily_count, p_daily_limit), 'daily_limit', p_daily_limit,
      'used', LEAST(v_daily_count, p_daily_limit), 'limit', p_daily_limit,
      'remaining', GREATEST(0, p_daily_limit - v_daily_count),
      'tier', v_tier, 'max_steps', v_existing.max_steps,
      'daily_reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'next_unlock_at', CASE WHEN v_next_unlock IS NOT NULL THEN to_char(v_next_unlock AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') ELSE NULL END,
      'resets_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'next_eligible_at', CASE WHEN v_next_unlock IS NOT NULL THEN to_char(v_next_unlock AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') ELSE NULL END
    );
  END IF;

  IF v_daily_count >= p_daily_limit THEN
    INSERT INTO public.user_usage (user_id, period_key, used, limit_val, tier, resets_at, updated_at)
    VALUES (p_user_id, v_period_key, LEAST(v_daily_count, p_daily_limit), p_daily_limit, v_tier, v_next_midnight, v_now)
    ON CONFLICT (user_id, period_key) DO UPDATE
      SET used = EXCLUDED.used,
          limit_val = EXCLUDED.limit_val,
          tier = EXCLUDED.tier,
          resets_at = EXCLUDED.resets_at,
          updated_at = v_now;
    RETURN jsonb_build_object(
      'allowed', false, 'code', 'QUOTA_EXCEEDED', 'reason', 'daily_limit',
      'daily_used', LEAST(v_daily_count, p_daily_limit), 'daily_limit', p_daily_limit,
      'used', LEAST(v_daily_count, p_daily_limit), 'limit', p_daily_limit, 'remaining', 0,
      'hourly_used', LEAST(v_hourly_count, p_hourly_limit), 'hourly_limit', p_hourly_limit,
      'tier', v_tier,
      'daily_reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'next_unlock_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'resets_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'next_eligible_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')
    );
  END IF;

  IF v_hourly_count >= p_hourly_limit THEN
    v_next_unlock := COALESCE(v_oldest_in_hour, v_now) + interval '60 minutes';
    RETURN jsonb_build_object(
      'allowed', false, 'code', 'QUOTA_EXCEEDED', 'reason', 'hourly_limit',
      'hourly_used', LEAST(v_hourly_count, p_hourly_limit), 'hourly_limit', p_hourly_limit,
      'daily_used', LEAST(v_daily_count, p_daily_limit), 'daily_limit', p_daily_limit,
      'used', LEAST(v_daily_count, p_daily_limit), 'limit', p_daily_limit,
      'remaining', GREATEST(0, p_daily_limit - v_daily_count),
      'tier', v_tier,
      'daily_reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'next_unlock_at', to_char(v_next_unlock AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'next_eligible_at', to_char(v_next_unlock AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'resets_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
      'reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')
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
    SET used = EXCLUDED.used,
        limit_val = EXCLUDED.limit_val,
        tier = EXCLUDED.tier,
        resets_at = EXCLUDED.resets_at,
        updated_at = v_now;

  v_next_unlock := CASE
    WHEN v_hourly_count + 1 >= p_hourly_limit THEN COALESCE(v_oldest_in_hour, v_now) + interval '60 minutes'
    ELSE NULL
  END;

  RETURN jsonb_build_object(
    'allowed', true, 'duplicate', false, 'event_id', v_inserted.id,
    'client_request_id', v_inserted.client_request_id,
    'hourly_used', v_hourly_count + 1, 'hourly_limit', p_hourly_limit,
    'daily_used', v_daily_count + 1, 'daily_limit', p_daily_limit,
    'used', v_daily_count + 1, 'limit', p_daily_limit,
    'remaining', GREATEST(0, p_daily_limit - (v_daily_count + 1)),
    'tier', v_tier, 'max_steps', v_inserted.max_steps,
    'daily_reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
    'next_unlock_at', CASE WHEN v_next_unlock IS NOT NULL THEN to_char(v_next_unlock AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') ELSE NULL END,
    'next_eligible_at', CASE WHEN v_next_unlock IS NOT NULL THEN to_char(v_next_unlock AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') ELSE NULL END,
    'resets_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
    'reset_at', to_char(v_next_midnight AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')
  );
END;
$$;

REVOKE ALL ON FUNCTION public.reserve_task_slot(uuid,text,text,text,integer,integer,integer)
FROM PUBLIC;
