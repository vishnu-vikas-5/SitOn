# StillOn — Complete Project Documentation

> **Privacy-First Plan-Change Detector across Android, Offline Web & macOS Desktop**  
> **Repository Commit:** `6a3daf3` | **Generated:** `2026-12-16`

---

## 1. Problem Statement & Product Philosophy

Calendar tools track when plans are created, whereas real-world plans change inside noisy chat threads (e.g. `"Review shifted to Monday"`, `"demo Room 302 ku shift aayiduchu"`). StillOn focuses on **detecting plan changes cleanly and safely**:

- **Detect Change & Update in Place:** Recognizes new events, date/time shifts, venue moves, cancellations, and reactivations without spawning duplicate entries.
- **Show Old Value → New Value + Verbatim Proof:** Every mutation logs a timeline entry (`CommitmentChangeEntity`) showing what changed alongside the exact message text, sender, timestamp, and extractor engine.
- **Never Overwrite Silently:** Ambiguous updates, low-confidence messages, or multi-candidate conflicts in a chat route to **Needs Review**.
- **Strict Chat Isolation:** Matches happen strictly inside the same `chatKey` (`appPackage::chatTitle`).
- **100% On-Device & Offline:** Zero cloud AI, zero backend, zero telemetry, zero remote network requests, and zero `INTERNET` permission in the Android APK.

---

## 2. Repository Structure & Platform Matrix

| Component | Entrypoints & Key Files | Purpose |
|---|---|---|
| `app/` (Android Native) | `MainActivity.kt`, `Navigation.kt`, `StillOnNotificationListener.kt`, `CommitmentPipeline.kt` | Kotlin + Jetpack Compose Material 3 app (`minSdk 31`, `compileSdk 36`) with Room v2, NotificationListenerService, LiteRT-LM, local reminders, JSON backup, share-sheet ingestion, and WhatsApp `.txt` import. |
| `web/` (Offline Web & Portal) | `index.html`, `download.html`, `tests.html`, `still-on-core.js` | Zero-dependency offline browser simulator/app, canonical shared JS engine (`still-on-core.js`), download portal (`StillOn.apk` + `stillon-mac-messages.py`), and browser test runner (`43` corpus + `7` integration checks). |
| `desktop/` (macOS Electron) | `main.mjs`, `preload.cjs`, `src/clipboard-watcher.mjs`, `src/folder-watcher.mjs`, `src/notification-probe.mjs`, `src/notification-reader.mjs` | Sandboxed Electron `^39.2.7` menu-bar app sharing `../web/still-on-core.js`, adding Tray mode, Quick Paste (`Cmd+Shift+S`), Clipboard Watcher, Watched Folder (`.txt`/`.zip`/`.json`), and Step 3.0/3.1 macOS Notification Store probe/reader. |

---

## 3. Privacy & Security Architecture

- **Android Zero `INTERNET` Permission:** Audited across both debug and release merged manifests (`grep -rn "INTERNET" app/build/intermediates/merged_manifest/` returned exit code `1`, zero matches). Uses only `POST_NOTIFICATIONS`, optional `RECORD_AUDIO`, and `BIND_NOTIFICATION_LISTENER_SERVICE`. Bundled ML Kit OCR remains disabled because its AAR injects `INTERNET`.
- **Offline Web:** Bundles local WOFF2 fonts (`web/fonts/`) with `@font-face` and runs over `file://` or localhost with zero network traffic. Versioned `localStorage` includes safe recovery for corrupted state.
- **Electron Sandbox Hardening:** `app.enableSandbox()`, `contextIsolation: true`, `nodeIntegration: false`, strict CSP (`connect-src 'none'`), typed IPC in `preload.cjs`, and `webRequest.onBeforeRequest` blocking external requests. Clipboard non-schedule chatter is discarded purely in RAM without storage or logging.

---

## 4. Android Native App (`app/`)

- **Core Stack:** AGP `9.0.1`, Kotlin `2.3.20`, KSP `2.3.6`, Compose BOM `2026.03.01`, Navigation3 `1.0.1`, Room `2.8.5` (`MIGRATION_1_2` + exported schema), Coroutines `1.10.2`, LiteRT-LM `0.19.1`.
- **Extraction (`EventExtractor`):**
  - `RuleBasedEventExtractor`: Relative dates (`today`, `tomorrow`, weekdays, `naalaiku`, `innaiku`), DST boundaries, 12h/24h & Tamil `4 maniku` times, venues, shifts/extensions/cancellations, tentative wording, deleted-notification ignoring, and noise rejection.
  - `LiteRtLmEventExtractor`: Optional sideloaded `.litertlm` model selected via SAF document picker (persistent URI permission + validation) enforcing a `4500 ms` timeout and falling back cleanly to `RuleBasedEventExtractor`.
- **5 Screens + Unified UI (`StillOnComponents.kt`):**
  - `OnboardingScreen`, `TodayScreen`, `DetailScreen`, `NeedsReviewScreen`, `DemoScreen`.
  - Styled identically to Web/Desktop using bundled static fonts (`app/src/main/res/font/`), `StillOnBackground` wave curves on `#B7DABB`, `ButterSurface` (`#F8FCAC`) cards with `1.5.dp` `#4A1414` borders, `stillOnNeoShadow`, and the sequential **Calendar → Analog Clock** `StillOnDateTimePickerDialog`.
- **Android 13+ Restricted Settings Fix:** Added `NotificationAccessHelper.openAppInfoSettings(context)` and an in-app 3-step banner in `OnboardingScreen` and `TodayScreen` guiding sideloaded APK users to **App Info → `⋮` → Allow restricted settings** (or bottom toggle on MIUI/HyperOS) without bypassing Android OS security.

---

## 5. Offline Web Platform (`web/`) & macOS Desktop (`desktop/`)

- **Canonical Engine (`web/still-on-core.js`):** Exports `30` symbols including `extractEvent`, `computeFingerprint` (SHA-256), `processIncomingMessageOnState`, `parseRealChatTranscript`, `importRealChatOnState`, `buildTodaySummaryOnState`, `findUpcomingRemindersOnState`, `exportBackupJson`, and `importBackupJsonOnState`.
- **Download Portal (`web/download.html`):** Links directly to `web/index.html` and `web/tests.html`, serving the minified arm64 release build `web/downloads/StillOn.apk` (`26 MB`) and offline Python exporter `web/downloads/stillon-mac-messages.py`.
- **Desktop Capture Modes (`desktop/`):**
  - **Watched Folder:** Auto-imports WhatsApp `.txt`/`.zip` (`adm-zip`) and Telegram `result.json` with SHA-256 deduplication and WAL/periodic watching.
  - **Clipboard Watcher:** OFF by default; inspects copied text strictly in memory and notifies on detected plans/changes.
  - **Quick Paste (`Cmd+Shift+S`):** Configurable global shortcut popup.
  - **Experimental Notification Reader (Step 3.0 / 3.1):** Read-only feasibility probe on macOS notification store (`~/Library/Group Containers/group.com.apple.usernoted/db2/db`), guarded behind Full Disk Access instructions (`fda-info.html`) and schema-change auto-disable failsafe.
  - **Packaged Deliverables:** Unsigned DMGs in `desktop/release/StillOn-1.0.0-arm64.dmg` (`107 MB`) and `desktop/release/StillOn-1.0.0.dmg` (`112 MB`).

---

## 6. Verified Build & Test Evidence

| Verification Check | Result | Scope / Evidence |
|---|---|---|
| `./gradlew testDebugUnitTest --no-daemon` | **PASS (17 / 17)** | `EventExtractorAndPipelineTest.xml`: `17` tests, `0` failed, `0` skipped. |
| `./gradlew assembleDebug assembleRelease --no-daemon` | **PASS** | `app-debug.apk` (`112 MB`), `app-release.apk` (`26 MB`), copied to `web/downloads/StillOn.apk`. |
| Merged Manifest `INTERNET` audit | **PASS (0 matches)** | `grep -rn "INTERNET" app/build/intermediates/merged_manifest/` returned exit `1`. |
| Shared Corpus (`web/test-cases.json`) + `web/tests.html` | **PASS (43 / 43)** | All 43 cases passed against `web/still-on-core.js`; `web/tests.html` adds 7 integration checks. |
| `cd desktop && npm test` | **PASS (8 / 8)** | All 8 Node tests in `desktop/test/desktop.test.mjs` passed cleanly. |
| `cd desktop && npm run build` | **PASS** | `verify-desktop.mjs` confirmed desktop artifacts and zero external URLs. |

---

## 7. Quick Start Commands

```bash
# Android tests + Debug & Release APKs
./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon

# Web offline server (open http://127.0.0.1:4173/download.html or tests.html)
python3 -m http.server 4173 --bind 127.0.0.1 --directory web

# macOS Desktop Electron app
cd desktop
npm install
npm test
npm run dev
npm run dist   # Outputs StillOn-1.0.0*.dmg into desktop/release/
```
