# Mimore — Native Android OS AI Agent

A calm, monochrome native Android OS assistant built with **Kotlin**, **Jetpack Compose**, **Hilt**, **Room**, and a **serverless backend gateway**.

## Architecture
- **`backend/`** — Vercel serverless AI gateway (`api/v1/agent-step.js`, `api/v1/health.js`) holding all provider keys (`GEMINI_API_KEY`, `GROQ_API_KEY`, `NVIDIA_NIM_API_KEY`, `OPENROUTER_API_KEY`) strictly in server environment variables with multimodal routing and `429`/timeout failover.
- **`perception/`** — `MimoreAccessibilityService`, `AccessibilityBridge`, `DeviceContextCollector` (installed apps, foreground state, IME/battery/network), `UiTreePruner` (compact indexed UI + structural fingerprinting + loading detection + screenshot fallback), `PiiRedactor` (local masking of passwords, OTPs, cards, CVVs, UPI IDs), `HardBlockGuard` (Level 4 app protection), and `ActionExecutor` (node taps, normalized coordinate taps, search-box tap-then-type + `ACTION_IME_ENTER` submit).
- **`brain/`** — `BackendProvider`, `LocalEdgeProvider` (Phase 3 stub), `ModelRouter`, `ExecutionStateTracker` (action blacklisting, stall detection, promo-dismiss dedupe, graceful stops), `AgentOrchestrator`, and `MimoreAgentForegroundService`.
- **`tier0/`** — Deterministic OS shortcuts (`MimoreNotificationListener`, `LocalFileFinder`, `IntentExecutor` with direct app launch, OS Settings jumps, and PDF share intents, plus `NotificationHelper`).
- **`overlay/`** — `FloatingHudOverlay` & `FloatingHudManager` (monochrome pocket-instrument ticker pill, expandable telemetry, Level 3 confirmation drawer, result sheet, and instant Kill Switch).
- **`ui/` & `data/`** — 4-section swipeable `HorizontalPager` (`Command`, `Library` with explicit user capture controls, `Actions` expandable step timeline, and `Settings`), Room (`VipRuleEntity`, `TaskLogEntity`, `LibraryItemEntity`), Android 12+ Splash Screen, and custom monochrome app icon.

## Authentication
- Firebase Authentication handles Google and email/password sign-in. The Android Firebase app config is in `app/google-services.json`.
- Enable **Email/Password** and **Google** under Firebase Console → Authentication → Sign-in method.
- The backend verifies Firebase ID tokens and uses Neon Postgres only for application data. Firebase UIDs are mapped deterministically to UUIDs for existing Postgres table compatibility.

## Setup
1. Deploy `backend/` to Vercel and configure `NEON_DATABASE_URL`, `FIREBASE_PROJECT_ID=mimore-47ec3`, and `FIREBASE_WEB_API_KEY`, along with the AI provider keys.
2. Copy `local.properties.example` to `local.properties` and set `mimore.backend.url` (or enter the Backend Service URL in **Settings** inside the app).
3. Build & test:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```
