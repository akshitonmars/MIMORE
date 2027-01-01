-- Serverless-safe live browser session control state for Mimore Desk
-- Allows POST /desk/session/control and POST /desk/chat/stream to share
-- pause/resume/release signals reliably across separate Vercel instances.

CREATE TABLE IF NOT EXISTS public.desk_live_sessions (
  session_id text PRIMARY KEY,
  owner_user_id uuid NOT NULL,
  status text NOT NULL DEFAULT 'running' CHECK (status IN ('running', 'paused', 'released')),
  current_url text NOT NULL DEFAULT '',
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_desk_live_sessions_updated
  ON public.desk_live_sessions (updated_at);
