# StillOn Desktop (macOS)

Offline Electron wrapper around the shared StillOn engine (`../web/still-on-core.js`) with macOS menu-bar (tray) capture, global Quick Paste shortcut, privacy-preserving clipboard watcher, watched export folder, and strict zero-network isolation.

---

## Security & Offline Guarantees

- **Zero Network Calls:** Main process blocks every outbound/inbound request (`webRequest.onBeforeRequest`) except local `file:` and `data:` URIs. Strict `Content-Security-Policy` sets `connect-src 'none'`.
- **Sandboxed Renderers:** `contextIsolation: true`, `nodeIntegration: false`, `sandbox: true`, `enableRemoteModule: false`, with IPC limited to a typed `contextBridge` allowlist in `preload.cjs`.
- **No Cloud AI / No Telemetry:** Shared deterministic parser (`web/still-on-core.js`) handles English & Tanglish dates, times, venues, shifts, ambiguity, and SHA-256 deduplication locally.
- **Zero Non-Schedule Retention:** When Clipboard Watcher is ON, copied text is evaluated purely in memory; anything not classified as a schedule event is discarded immediately—never stored, never logged, never written to disk.

---

## Capture Modes

| Capture Mode | Mode | Default | How to Enable & Use |
|---|---|---|---|
| **Watched Folder** (`.txt`, `.zip`, `.json`) | **Automatic** | Off (no folder) | Menu bar → **Watched Folder → Choose Folder…**. Drop WhatsApp exports (`.txt` / `.zip`) or Telegram exports (`result.json`). Files are read once locally and deduped via SHA-256. |
| **Clipboard Watcher** | **Automatic (strict filter)** | **OFF** | Menu bar → **Clipboard Watcher**. Prompts once for a chat label (remembered across sessions). Non-schedule text is discarded in memory. |
| **Quick Paste** (`Cmd+Shift+S`) | **One-Tap Global Shortcut** | **ON** (`Cmd+Shift+S`) | Press `Cmd+Shift+S` from any app (or Menu bar → **Quick Paste**). Configurable in Tray → **Global Shortcut**. |
| **In-App Manual Add / Real Chat Import** | **Manual** | Always available | Open StillOn → **+ Add Plan** (calendar + analog clock picker) or **Import Real Chat**. |
| **Experimental Notification Reader** | **Disabled** (Step 3.0 probe) | **OFF / Disabled** | Requires Full Disk Access (`~/Library/Group Containers/group.com.apple.usernoted/db2/db`). View live read-only Step 3.0 probe status in Menu bar → **Experimental → Run Step 3.0 Read-Only Probe…**. |

> **Full Disk Access (FDA):** StillOn never attempts to request or bypass Full Disk Access programmatically. If you choose to inspect macOS Notification Store readability on your Mac, open **System Settings → Privacy & Security → Full Disk Access**, click **+**, add **StillOn**, and click **Re-run Read-Only Probe**.

> **macOS Services (`Send to StillOn`):** Skipped in this unsigned Electron build because system-wide `NSServices` requires compiling a native Objective-C++/AppKit `servicesProvider` binary inside the bundle and flushing macOS's `pbs` cache. Use **`Cmd+Shift+S` (Quick Paste)** or **Clipboard Watcher** instead.

---

## Development, Tests & Packaging

```bash
cd desktop
npm install       # Installs Electron, electron-builder, adm-zip
npm test          # Runs Node unit tests (shared core, exports, dedupe, clipboard privacy, isolation)
npm run build     # Verifies desktop assets & zero external URLs
npm run dev       # Starts StillOn in menu bar + window mode
npm run dist      # Builds unsigned macOS .dmg into desktop/release/
```

### Opening the Unsigned `.dmg` Build on macOS

The `.dmg` packaged by `npm run dist` is **unsigned** (`identity: null`). When launching **StillOn.app** for the first time:

1. Drag **StillOn** into **Applications** inside the `.dmg`.
2. **Right-click** (or Control-click) **StillOn.app** → click **Open** → click **Open** again in the Gatekeeper dialog *(or allow under System Settings → Privacy & Security → Open Anyway)*.
