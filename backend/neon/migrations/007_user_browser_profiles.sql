-- Persistent per-user Steel.dev browser profiles for Google & site logins.
-- One isolated Steel profile per authenticated owner_uid (Firebase UID -> UUID).

CREATE TABLE IF NOT EXISTS public.user_browser_profiles (
  owner_uid uuid PRIMARY KEY,
  steel_profile_id text NOT NULL DEFAULT '',
  status text NOT NULL DEFAULT 'none' CHECK (status IN ('ready', 'uploading', 'none')),
  account_hint text NOT NULL DEFAULT 'Google & saved sites',
  last_used_at timestamptz,
  updated_at timestamptz NOT NULL DEFAULT now()
);
