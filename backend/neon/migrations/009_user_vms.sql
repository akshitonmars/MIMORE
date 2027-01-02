-- Persistent per-user E2B Desktop VM mapping so Desk resumes the user's
-- already signed-in Chrome profile instead of booting a blank browser.

CREATE TABLE IF NOT EXISTS public.user_vms (
  owner_uid uuid PRIMARY KEY,
  sandbox_id text NOT NULL,
  status text NOT NULL DEFAULT 'paused' CHECK (status IN ('running', 'paused', 'none')),
  updated_at timestamptz NOT NULL DEFAULT now()
);
