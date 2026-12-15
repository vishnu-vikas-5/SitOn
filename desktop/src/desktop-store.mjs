import fs from "node:fs";
import path from "node:path";

const STORE_VERSION = 1;

export class DesktopStore {
  constructor(filePath, core) {
    this.filePath = filePath;
    this.core = core;
    this.state = this._createDesktopDefaultState();
    this.config = {
      clipboardWatcherEnabled: false, // Always OFF by default
      clipboardChatLabel: null,       // Asked & remembered when user enables clipboard watcher
      watchedFolder: null,
      shortcut: "CommandOrControl+Shift+S",
      experimentalNotificationReader: false, // Off by default (Step 3.0 probe)
      notificationBundleAllowlist: ["net.whatsapp.WhatsApp"],
      lastNotificationAppleDate: 0,
      processedFiles: {},
    };
    this.load();
  }

  _createDesktopDefaultState() {
    const st = this.core.createDefaultState();
    // Enforce allowlist privacy rule by default on Desktop
    st.strictChatFilter = true;
    return st;
  }

  load() {
    try {
      if (!fs.existsSync(this.filePath)) return;
      const raw = fs.readFileSync(this.filePath, "utf8");
      const parsed = JSON.parse(raw);
      if (parsed && parsed.storeVersion === STORE_VERSION) {
        if (parsed.state) {
          this.state = this.core.hydrateState(parsed.state);
        }
        if (parsed.config) {
          this.config = {
            ...this.config,
            ...parsed.config,
            // Hard rule: never start clipboard watcher active on launch unless user toggles it ON
            clipboardWatcherEnabled: false,
            experimentalNotificationReader: false,
          };
        }
      }
    } catch {
      this.state = this._createDesktopDefaultState();
    }
  }

  save() {
    try {
      fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
      const payload = {
        storeVersion: STORE_VERSION,
        state: this.core.serializeState(this.state),
        config: this.config,
      };
      fs.writeFileSync(this.filePath, JSON.stringify(payload, null, 2), "utf8");
    } catch {
      // Ignore disk write failure gracefully
    }
  }

  replaceStateFromUi(serialized) {
    this.state = this.core.hydrateState(serialized);
    this.save();
  }

  getSerializedState() {
    return this.core.serializeState(this.state);
  }
}
