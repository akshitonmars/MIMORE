-- Mimore Neon migration 003
-- Server-authoritative Mimore Context v1 storage:
--   - public.context_style_profiles: per-user Texting DNA & Pro Relationship Profiles
--   - public.context_sessions: fair, idempotent daily session ledger & turn counter
-- Safe to run multiple times (idempotent).

CREATE TABLE IF NOT EXISTS public.context_style_profiles (
  user_id uuid NOT NULL,
  profile_id text NOT NULL,
  name text NOT NULL DEFAULT 'Default',
  relationship_tone text NOT NULL DEFAULT 'friend',
  is_default boolean NOT NULL DEFAULT false,
  profile_json jsonb NOT NULL,
  samples_json jsonb NOT NULL DEFAULT '[]'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id)
);

CREATE INDEX IF NOT EXISTS idx_context_style_profiles_user_updated
  ON public.context_style_profiles (user_id, is_default DESC, updated_at DESC);

CREATE TABLE IF NOT EXISTS public.context_sessions (
  session_id text NOT NULL,
  user_id uuid NOT NULL,
  period_key text NOT NULL,
  contact_name text NOT NULL DEFAULT '',
  goal_preview text NOT NULL DEFAULT '',
  mode text NOT NULL DEFAULT 'whisper' CHECK (mode IN ('whisper', 'stand_in')),
  charged boolean NOT NULL DEFAULT false,
  turns_used integer NOT NULL DEFAULT 0 CHECK (turns_used >= 0),
  unbilled_drafts integer NOT NULL DEFAULT 0 CHECK (unbilled_drafts >= 0),
  status text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'paused', 'done')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (session_id, user_id, period_key)
);

CREATE INDEX IF NOT EXISTS idx_context_sessions_user_period_charged
  ON public.context_sessions (user_id, period_key, charged);

CREATE INDEX IF NOT EXISTS idx_context_sessions_user_updated
  ON public.context_sessions (user_id, updated_at DESC);
