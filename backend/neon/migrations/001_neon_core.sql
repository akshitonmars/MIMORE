-- Mimore Neon migration 001
-- Application data is accessed only by the trusted Mimore API server.
-- Identity is provided by Firebase Authentication; Postgres remains the application data store.

CREATE TABLE IF NOT EXISTS public.profiles (
  id uuid PRIMARY KEY,
  email text,
  display_name text NOT NULL DEFAULT '',
  username text UNIQUE,
  avatar_url text,
  auth_provider text NOT NULL DEFAULT 'firebase',
  plan text NOT NULL DEFAULT 'free' CHECK (plan IN ('free','pro')),
  timezone text NOT NULL DEFAULT 'UTC',
  theme_preference text NOT NULL DEFAULT 'warm_dark'
    CHECK (theme_preference IN ('system','warm_dark','warm_light')),
  notifications_enabled boolean NOT NULL DEFAULT true,
  onboarding_completed boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.task_usage_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL,
  client_request_id text NOT NULL UNIQUE,
  goal_preview text NOT NULL DEFAULT '',
  local_date date NOT NULL,
  timezone text NOT NULL DEFAULT 'UTC',
  status text NOT NULL DEFAULT 'reserved'
    CHECK (status IN ('reserved','running','completed','failed','cancelled')),
  steps_used integer NOT NULL DEFAULT 0 CHECK (steps_used >= 0),
  max_steps integer NOT NULL DEFAULT 20 CHECK (max_steps BETWEEN 1 AND 30),
  started_at timestamptz NOT NULL DEFAULT now(),
  finished_at timestamptz
);

CREATE INDEX IF NOT EXISTS idx_task_usage_user_started
  ON public.task_usage_events(user_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_task_usage_user_local_date
  ON public.task_usage_events(user_id, local_date);

CREATE TABLE IF NOT EXISTS public.pro_waitlist (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL UNIQUE,
  email text NOT NULL,
  display_name text NOT NULL DEFAULT '',
  status text NOT NULL DEFAULT 'waitlisted'
    CHECK (status IN ('waitlisted','invited','active','removed')),
  source text NOT NULL DEFAULT 'android_app',
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION public.touch_profile_updated_at()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  NEW.updated_at := now();
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_touch_profile_updated_at ON public.profiles;
CREATE TRIGGER trg_touch_profile_updated_at
BEFORE UPDATE ON public.profiles
FOR EACH ROW EXECUTE FUNCTION public.touch_profile_updated_at();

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
  v_tz text := COALESCE(NULLIF(trim(p_timezone),''),'UTC');
  v_local_date date;
  v_next_midnight timestamptz;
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

  IF p_user_id IS NULL OR COALESCE(trim(p_client_request_id),'') = '' THEN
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
    RETURN jsonb_build_object(
      'allowed', true, 'duplicate', true, 'event_id', v_existing.id,
      'client_request_id', v_existing.client_request_id, 'max_steps', v_existing.max_steps
    );
  END IF;

  SELECT count(*) INTO v_daily_count
  FROM public.task_usage_events
  WHERE user_id = p_user_id AND local_date = v_local_date;
  IF v_daily_count >= p_daily_limit THEN
    RETURN jsonb_build_object(
      'allowed', false, 'reason', 'daily_limit', 'daily_used', v_daily_count,
      'daily_limit', p_daily_limit, 'hourly_limit', p_hourly_limit, 'reset_at', v_next_midnight
    );
  END IF;

  SELECT count(*), min(started_at)
  INTO v_hourly_count, v_oldest_in_hour
  FROM public.task_usage_events
  WHERE user_id = p_user_id AND started_at > (v_now - interval '60 minutes');
  IF v_hourly_count >= p_hourly_limit THEN
    RETURN jsonb_build_object(
      'allowed', false, 'reason', 'hourly_limit', 'hourly_used', v_hourly_count,
      'hourly_limit', p_hourly_limit, 'daily_used', v_daily_count, 'daily_limit', p_daily_limit,
      'next_eligible_at', v_oldest_in_hour + interval '60 minutes', 'reset_at', v_next_midnight
    );
  END IF;

  INSERT INTO public.task_usage_events(
    user_id, client_request_id, goal_preview, local_date, timezone, status, max_steps, started_at
  )
  VALUES (
    p_user_id, p_client_request_id, left(COALESCE(p_goal_preview,''),120),
    v_local_date, v_tz, 'running', p_max_steps, v_now
  )
  RETURNING * INTO v_inserted;

  RETURN jsonb_build_object(
    'allowed', true, 'duplicate', false, 'event_id', v_inserted.id,
    'client_request_id', v_inserted.client_request_id, 'hourly_used', v_hourly_count + 1,
    'hourly_limit', p_hourly_limit, 'daily_used', v_daily_count + 1,
    'daily_limit', p_daily_limit, 'max_steps', v_inserted.max_steps,
    'next_eligible_at', CASE WHEN v_hourly_count + 1 >= p_hourly_limit
      THEN v_now + interval '60 minutes' ELSE NULL END,
    'reset_at', v_next_midnight
  );
END;
$$;

REVOKE ALL ON FUNCTION public.reserve_task_slot(uuid,text,text,text,integer,integer,integer)
FROM PUBLIC;
