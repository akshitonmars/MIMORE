# Mimore Backend Gateway

Serverless AI routing proxy for Mimore Android. Holds all provider API keys (`GEMINI_API_KEY`, `GROQ_API_KEY`, `NVIDIA_NIM_API_KEY`, `OPENROUTER_API_KEY`) strictly in server environment variables and handles multimodal planning, fast XML step routing, and automatic `429`/timeout failover.

## Deploy to Vercel
```bash
cd backend
vercel --prod
```

Set environment variables in Vercel Dashboard (`Project Settings -> Environment Variables`):
- `NEON_DATABASE_URL` — Neon Postgres connection string.
- `FIREBASE_PROJECT_ID=mimore-47ec3` — Firebase project used to verify ID tokens.
- `FIREBASE_WEB_API_KEY` — Firebase Web API key, used by the authenticated account-deletion endpoint.
- `GEMINI_API_KEY`, `GROQ_API_KEY`, `NVIDIA_NIM_API_KEY`, `OPENROUTER_API_KEY`.
- `MIMORE_CLIENT_TOKEN` *(optional client token)*.

In Firebase Console, enable the **Email/Password** and **Google** providers under **Authentication -> Sign-in method**. The backend validates Firebase ID tokens; Neon Auth is not used.

Then point the Android app to your deployed URL via `mimore.backend.url` in `local.properties` or in the app's **Settings -> Backend Service** panel.
