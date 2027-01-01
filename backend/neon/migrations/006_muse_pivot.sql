-- Muse Pivot schema: background jobs, FCM tokens, OAuth connectors,
-- write-action approvals, recurring monitors, and user feedback reports.

CREATE TABLE IF NOT EXISTS public.user_fcm_tokens (
  token text PRIMARY KEY,
  owner_user_id uuid NOT NULL,
  platform text NOT NULL DEFAULT 'android',
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_user_fcm_tokens_owner ON public.user_fcm_tokens (owner_user_id);

CREATE TABLE IF NOT EXISTS public.desk_jobs (
  job_id text PRIMARY KEY,
  thread_id text NOT NULL,
  owner_user_id uuid NOT NULL,
  status text NOT NULL DEFAULT 'running'
    CHECK (status IN ('running', 'waiting_for_user', 'waiting_for_approval', 'completed', 'failed', 'stopped')),
  current_step text NOT NULL DEFAULT 'Thinking',
  steel_session_id text NOT NULL DEFAULT '',
  live_urls jsonb NOT NULL DEFAULT '{}'::jsonb,
  partial_markdown text NOT NULL DEFAULT '',
  final_markdown text NOT NULL DEFAULT '',
  sources jsonb NOT NULL DEFAULT '[]'::jsonb,
  follow_ups jsonb NOT NULL DEFAULT '[]'::jsonb,
  thread_title text NOT NULL DEFAULT '',
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_desk_jobs_owner_thread ON public.desk_jobs (owner_user_id, thread_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS public.user_connectors (
  owner_user_id uuid NOT NULL,
  provider text NOT NULL,
  access_token_enc text NOT NULL,
  refresh_token_enc text NOT NULL DEFAULT '',
  expires_at timestamptz,
  account_label text NOT NULL DEFAULT '',
  scopes text NOT NULL DEFAULT '',
  connected_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (owner_user_id, provider)
);

CREATE TABLE IF NOT EXISTS public.desk_approvals (
  approval_id text PRIMARY KEY,
  job_id text NOT NULL DEFAULT '',
  thread_id text NOT NULL DEFAULT '',
  owner_user_id uuid NOT NULL,
  provider text NOT NULL,
  tool_name text NOT NULL,
  action_title text NOT NULL,
  summary_fields jsonb NOT NULL DEFAULT '[]'::jsonb,
  payload_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'approved', 'cancelled', 'executed', 'failed')),
  decision_result jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  decided_at timestamptz
);
CREATE INDEX IF NOT EXISTS idx_desk_approvals_owner ON public.desk_approvals (owner_user_id, status);

CREATE TABLE IF NOT EXISTS public.desk_monitors (
  monitor_id text PRIMARY KEY,
  owner_user_id uuid NOT NULL,
  title text NOT NULL,
  prompt text NOT NULL,
  frequency text NOT NULL DEFAULT 'daily' CHECK (frequency IN ('6h', 'daily', 'weekly')),
  last_run_at timestamptz,
  last_summary text NOT NULL DEFAULT '',
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_desk_monitors_owner ON public.desk_monitors (owner_user_id, is_active);

CREATE TABLE IF NOT EXISTS public.feedback_reports (
  report_id text PRIMARY KEY,
  owner_user_id uuid NOT NULL,
  thread_id text NOT NULL DEFAULT '',
  message_id text NOT NULL DEFAULT '',
  reason text NOT NULL,
  note text NOT NULL DEFAULT '',
  excerpt text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now()
);
