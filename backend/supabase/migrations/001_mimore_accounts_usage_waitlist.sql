-- Mimore Supabase Schema Migration: Accounts, Free Plan Usage Enforcement & Pro Early Access Waitlist
-- Run this in Supabase Dashboard -> SQL Editor (or via supabase db push).

create extension if not exists pgcrypto;

-- 1. User Profiles (1:1 with auth.users)
create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text,
  display_name text not null default '',
  username text unique,
  avatar_url text,
  auth_provider text not null default 'email',
  plan text not null default 'free' check (plan in ('free', 'pro')),
  timezone text not null default 'UTC',
  theme_preference text not null default 'warm_dark' check (theme_preference in ('system', 'warm_dark', 'warm_light')),
  notifications_enabled boolean not null default true,
  onboarding_completed boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.profiles enable row level security;

drop policy if exists "Users read own profile" on public.profiles;
create policy "Users read own profile" on public.profiles
  for select using (auth.uid() = id);

drop policy if exists "Users update own profile" on public.profiles;
create policy "Users update own profile" on public.profiles
  for update using (auth.uid() = id)
  with check (auth.uid() = id);

drop policy if exists "Users insert own profile" on public.profiles;
create policy "Users insert own profile" on public.profiles
  for insert with check (auth.uid() = id);

-- Prevent users from self-upgrading plan via direct client PATCH
create or replace function public.protect_profile_plan()
returns trigger language plpgsql as $$
begin
  if current_setting('role', true) = 'authenticated' and new.plan is distinct from old.plan then
    new.plan := old.plan;
  end if;
  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_protect_profile_plan on public.profiles;
create trigger trg_protect_profile_plan
  before update on public.profiles
  for each row execute function public.protect_profile_plan();

-- Auto-create profile row on new auth.users signup (email or Google OAuth)
create or replace function public.handle_new_auth_user()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  insert into public.profiles (id, email, display_name, avatar_url, auth_provider)
  values (
    new.id,
    new.email,
    coalesce(new.raw_user_meta_data ->> 'full_name', new.raw_user_meta_data ->> 'name', split_part(coalesce(new.email, ''), '@', 1)),
    coalesce(new.raw_user_meta_data ->> 'avatar_url', new.raw_user_meta_data ->> 'picture'),
    coalesce(new.raw_app_meta_data ->> 'provider', 'email')
  )
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_auth_user();

-- 2. Task Usage Events (atomic rolling-hour + local-midnight daily enforcement)
create table if not exists public.task_usage_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  client_request_id text not null unique,
  goal_preview text not null default '',
  local_date date not null,
  timezone text not null default 'UTC',
  status text not null default 'reserved' check (status in ('reserved', 'running', 'completed', 'failed', 'cancelled')),
  steps_used integer not null default 0 check (steps_used >= 0),
  max_steps integer not null default 20 check (max_steps between 1 and 30),
  started_at timestamptz not null default now(),
  finished_at timestamptz
);

create index if not exists idx_task_usage_user_started
  on public.task_usage_events (user_id, started_at desc);

create index if not exists idx_task_usage_user_local_date
  on public.task_usage_events (user_id, local_date);

alter table public.task_usage_events enable row level security;

drop policy if exists "Users read own usage events" on public.task_usage_events;
create policy "Users read own usage events" on public.task_usage_events
  for select using (auth.uid() = user_id);

-- Direct inserts/updates restricted to service_role RPC so limits cannot be bypassed from client

-- 3. Pro Early Access Waitlist (never publicly readable)
create table if not exists public.pro_waitlist (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null unique references auth.users(id) on delete cascade,
  email text not null,
  display_name text not null default '',
  status text not null default 'waitlisted' check (status in ('waitlisted', 'invited', 'active', 'removed')),
  source text not null default 'android_app',
  created_at timestamptz not null default now()
);

alter table public.pro_waitlist enable row level security;

drop policy if exists "Users read own waitlist row" on public.pro_waitlist;
create policy "Users read own waitlist row" on public.pro_waitlist
  for select using (auth.uid() = user_id);

drop policy if exists "Users insert own waitlist row" on public.pro_waitlist;
create policy "Users insert own waitlist row" on public.pro_waitlist
  for insert with check (auth.uid() = user_id);

-- 4. Atomic Reservation RPC (run with service_role from Vercel backend)
create or replace function public.reserve_task_slot(
  p_user_id uuid,
  p_client_request_id text,
  p_timezone text default 'UTC',
  p_goal_preview text default '',
  p_hourly_limit integer default 1,
  p_daily_limit integer default 5,
  p_max_steps integer default 20
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_now timestamptz := now();
  v_tz text := coalesce(nullif(trim(p_timezone), ''), 'UTC');
  v_local_date date;
  v_next_midnight timestamptz;
  v_existing public.task_usage_events%rowtype;
  v_hourly_count integer;
  v_oldest_in_hour timestamptz;
  v_daily_count integer;
  v_inserted public.task_usage_events%rowtype;
begin
  -- Validate timezone safely
  begin
    v_local_date := (v_now at time zone v_tz)::date;
    v_next_midnight := ((v_local_date + 1)::timestamp at time zone v_tz);
  exception when others then
    v_tz := 'UTC';
    v_local_date := (v_now at time zone 'UTC')::date;
    v_next_midnight := ((v_local_date + 1)::timestamp at time zone 'UTC');
  end;

  -- Serialize reservations per user within this transaction
  perform pg_advisory_xact_lock(hashtext(p_user_id::text));

  -- Idempotency check: duplicate submissions never consume another slot
  select * into v_existing
    from public.task_usage_events
    where client_request_id = p_client_request_id
      and user_id = p_user_id;

  if found then
    return jsonb_build_object(
      'allowed', true,
      'duplicate', true,
      'event_id', v_existing.id,
      'client_request_id', v_existing.client_request_id,
      'max_steps', v_existing.max_steps
    );
  end if;

  -- Daily count (local midnight reset)
  select count(*) into v_daily_count
    from public.task_usage_events
    where user_id = p_user_id
      and local_date = v_local_date;

  if v_daily_count >= p_daily_limit then
    return jsonb_build_object(
      'allowed', false,
      'reason', 'daily_limit',
      'daily_used', v_daily_count,
      'daily_limit', p_daily_limit,
      'hourly_limit', p_hourly_limit,
      'reset_at', v_next_midnight
    );
  end if;

  -- Rolling 60-minute window
  select count(*), min(started_at) into v_hourly_count, v_oldest_in_hour
    from public.task_usage_events
    where user_id = p_user_id
      and started_at > (v_now - interval '60 minutes');

  if v_hourly_count >= p_hourly_limit then
    return jsonb_build_object(
      'allowed', false,
      'reason', 'hourly_limit',
      'hourly_used', v_hourly_count,
      'hourly_limit', p_hourly_limit,
      'daily_used', v_daily_count,
      'daily_limit', p_daily_limit,
      'next_eligible_at', v_oldest_in_hour + interval '60 minutes',
      'reset_at', v_next_midnight
    );
  end if;

  insert into public.task_usage_events (
    user_id, client_request_id, goal_preview, local_date, timezone, status, max_steps, started_at
  ) values (
    p_user_id, p_client_request_id, left(coalesce(p_goal_preview, ''), 120), v_local_date, v_tz, 'running', p_max_steps, v_now
  )
  returning * into v_inserted;

  return jsonb_build_object(
    'allowed', true,
    'duplicate', false,
    'event_id', v_inserted.id,
    'client_request_id', v_inserted.client_request_id,
    'hourly_used', v_hourly_count + 1,
    'hourly_limit', p_hourly_limit,
    'daily_used', v_daily_count + 1,
    'daily_limit', p_daily_limit,
    'max_steps', v_inserted.max_steps,
    'next_eligible_at', case when v_hourly_count + 1 >= p_hourly_limit then v_now + interval '60 minutes' else null end,
    'reset_at', v_next_midnight
  );
end;
$$;

revoke all on function public.reserve_task_slot(uuid, text, text, text, integer, integer, integer) from public, anon, authenticated;
grant execute on function public.reserve_task_slot(uuid, text, text, text, integer, integer, integer) to service_role;

-- 5. Avatars Storage Bucket (create manually in Supabase Storage as 'avatars' if desired)
-- Suggested storage policies (authenticated users write only inside their own uid prefix):
-- create policy "Avatar public read" on storage.objects for select using (bucket_id = 'avatars');
-- create policy "Avatar user upload" on storage.objects for insert with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);
-- create policy "Avatar user update" on storage.objects for update using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);
-- create policy "Avatar user delete" on storage.objects for delete using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);
