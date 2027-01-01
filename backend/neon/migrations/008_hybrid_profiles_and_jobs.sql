-- Hybrid Architecture migration:
-- 1. Portable AES-256-GCM encrypted login snapshots inside `user_browser_profiles`
-- 2. Provider + session_id columns inside `desk_jobs` (steel | e2b)

ALTER TABLE IF EXISTS public.user_browser_profiles
  ADD COLUMN IF NOT EXISTS storage_state_enc text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS profile_archive_enc text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS profile_archive_path text NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS provider text NOT NULL DEFAULT 'e2b';

ALTER TABLE IF EXISTS public.desk_jobs
  ADD COLUMN IF NOT EXISTS provider text NOT NULL DEFAULT 'steel',
  ADD COLUMN IF NOT EXISTS session_id text NOT NULL DEFAULT '';
