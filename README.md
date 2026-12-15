# Mimore — Phase 1 MVP

A native consumer Android OS AI agent built with **Kotlin**, **Jetpack Compose**, **Hilt**, **Room**, and **Material 3** in a tactile monochrome daylight aesthetic (`PaperWhite`, `CardStock`, `GraphiteGray`, `InkBlack`).

## Architecture
- **`perception/`** — `MimoreAccessibilityService`, `AccessibilityBridge`, `UiTreePruner` (compact <800 token indexed UI representation + API 30 screenshot fallback), `PiiRedactor` (masks passwords, OTPs, card numbers, CVVs, UPI IDs locally before any cloud call), `HardBlockGuard` (Level 4 protection for banking/UPI/password managers/security screens), and `ActionExecutor`.
- **`tier0/`** — Deterministic OS shortcuts without LLM inference: `MimoreNotificationListener` (WhatsApp VIP matching + silent `RemoteInput` replies), `LocalFileFinder` (MediaStore + SAF + Downloads/Documents PDF search), `IntentExecutor` (direct app launches, deep links, `ACTION_SEND` Share Intents via `FileProvider`), and `NotificationHelper`.
- **`brain/`** — Swappable `ModelProvider` (`GeminiProvider`, `OpenAiCompatibleProvider` for Groq/NVIDIA NIM, `LocalEdgeProvider` Phase 3 stub), `ModelRouter` (fast XML routing, multimodal escalation, 429/timeout failover), `AgentOrchestrator` (`Observe -> Think -> Check Permission -> Act`, `maxSteps = 15`, popup-dismissal reflex, instant kill switch), and `MimoreAgentForegroundService`.
- **`overlay/`** — `FloatingHudManager` & `FloatingHudOverlay` (`TYPE_APPLICATION_OVERLAY` monochrome pill with live step counter, instant Kill Switch, Level 3 confirmation card, and structured result comparison sheet).
- **`data/` & `ui/`** — Room (`VipRuleEntity`, `TaskLogEntity`), AES-256 `EncryptedSharedPreferences`, Onboarding Checklist, Home Command Bar, VIP Rules screen, and Router/Key Settings.

## Build & Test
```bash
./gradlew testDebugUnitTest assembleDebug
```
