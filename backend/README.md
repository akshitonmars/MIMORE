# Mimore Backend Gateway

Serverless AI routing proxy and application services for Mimore Android. Holds all provider API keys strictly in server environment variables and handles multimodal planning, fast XML step routing, and provider failover.

## Deploy to Vercel
```bash
cd backend
vercel --prod
```

Set environment variables in Vercel Dashboard (`Project Settings -> Environment Variables`):
- `NEON_DATABASE_URL` — Neon Postgres connection string.
- `FIREBASE_PROJECT_ID=mimore-47ec3` — Firebase project used to verify ID tokens.
- `FIREBASE_WEB_API_KEY` — Firebase Web API key, used by the authenticated account-deletion endpoint.
- AI provider keys required by the features you enable.
- `MIMORE_CLIENT_TOKEN` *(optional client token)*.

In Firebase Console, enable **Email/Password** under **Authentication -> Sign-in method**. The backend validates Firebase ID tokens; Neon Auth is not used.

## Usage plans

Usage is enforced server-side per authenticated account:
- Free: 3 tasks per rolling 60 minutes, 10 tasks per local calendar day, and up to 15 AI steps per task.
- Pro: 5 tasks per rolling 60 minutes, 30 tasks per local calendar day, and up to 30 AI steps per task.
- Retries with the same task request ID are idempotent and do not reserve another task.
- Daily allowances reset at midnight in the user's submitted timezone.

The account's `profiles.plan` value selects the server-side plan. New accounts default to `free`; Pro access is granted only to accounts whose plan is set to `pro`.

## Android update manifest

The public, unauthenticated manifest is available at:

```
GET /v1/app/update?versionCode=13&distribution=direct
GET /v1/app/update?versionCode=13&distribution=play
```

It is intentionally public so the app can check for updates before sign-in. The endpoint returns the latest version code/name, minimum supported version, release notes, and distribution-specific update destination. It does not deliver or install APKs itself.

Configure these variables in the Vercel project:
- `MIMORE_ANDROID_LATEST_VERSION_CODE` — current published Android versionCode (required to enable the manifest).
- `MIMORE_ANDROID_MIN_SUPPORTED_VERSION_CODE` — oldest supported versionCode; older installs receive `force_update=true`.
- `MIMORE_ANDROID_LATEST_VERSION_NAME` and `MIMORE_ANDROID_RELEASE_NOTES`.
- `MIMORE_ANDROID_RELEASE_CHANNEL=stable`.
- `MIMORE_ANDROID_APK_URL` — HTTPS URL to the signed APK for direct distribution.
- `MIMORE_ANDROID_APK_SHA256` — required 64-character SHA-256 digest before a direct APK update is advertised.
- `MIMORE_ANDROID_PLAY_STORE_URL` — optional Play listing override.
- `MIMORE_ANDROID_FORCE_UPDATE=false` — use only for an urgent release.

For Play installs, the manifest returns the Play listing and the Android client should use Play Core In-App Updates. For direct installs, the manifest returns the signed APK URL and digest; the Android client must verify the digest and ask the user to approve Android's package installer. Keep the same application ID, signing certificate, and monotonically increasing versionCode across channels if users are expected to move between them.

Changing backend configuration or AI behavior can take effect without an APK update. Native Android code, permissions, and native dependencies still require a newly signed Android release. The manifest endpoint is the server-side foundation; client-side update checking and installation are a separate Android implementation step.

Point the Android app to your deployed URL via `mimore.backend.url` in `local.properties` or in the app's **Settings -> Backend Service** panel.
