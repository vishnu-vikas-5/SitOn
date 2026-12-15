import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { execFileSync } from "node:child_process";

const APPLE_EPOCH_OFFSET_SEC = 978307200;

export const DEFAULT_ALLOWED_BUNDLE_MAP = {
  "net.whatsapp.WhatsApp": "com.whatsapp",
  "net.whatsapp.WhatsAppSMB": "com.whatsapp.w4b",
  "desktop.WhatsApp": "com.whatsapp",
  "ru.keepcoder.Telegram": "org.telegram.messenger",
  "org.telegram.desktop": "org.telegram.messenger",
  "com.tinyspeck.slackmacgap": "com.Slack",
};

/**
 * Strictly read-only Notification Store reader (Step 3.1).
 * Only starts when Step 3.0 probe has passed (FDA granted & WhatsApp text readable).
 * Copies DB into ephemeral temp dir with sidecars, reads via sqlite3 `?mode=ro` + plistlib,
 * deletes temp files in `finally`, filters to explicit bundle allowlist BEFORE decoding bodies,
 * discards non-schedule messages in memory, and disables itself on any schema/decode error.
 */
export class NotificationReader {
  constructor({
    core,
    getDbPath,
    getAllowedBundles,
    getLastSeenAppleDate,
    setLastSeenAppleDate,
    onScheduleAccepted,
    onUnsupportedFailure,
    pollIntervalMs = 1500,
    runPythonQuery = null,
  }) {
    this.core = core;
    this.getDbPath = getDbPath;
    this.getAllowedBundles = getAllowedBundles;
    this.getLastSeenAppleDate = getLastSeenAppleDate;
    this.setLastSeenAppleDate = setLastSeenAppleDate;
    this.onScheduleAccepted = onScheduleAccepted;
    this.onUnsupportedFailure = onUnsupportedFailure || (() => {});
    this.pollIntervalMs = pollIntervalMs;
    this._runPythonQuery = runPythonQuery;

    this.enabled = false;
    this._timer = null;
    this._watcher = null;
    this._debounceTimer = null;
    this._lastStatSig = null;
  }

  start() {
    if (this.enabled) return;
    this.enabled = true;
    this._lastStatSig = null;
    this._timer = setInterval(() => {
      this.pollOnce();
    }, this.pollIntervalMs);
    this._timer.unref?.();

    const dbPath = this.getDbPath?.();
    if (dbPath && !this._runPythonQuery) {
      try {
        this._watcher = fs.watch(path.dirname(dbPath), { persistent: false }, (_ev, fname) => {
          if (fname && !String(fname).startsWith("db")) return;
          clearTimeout(this._debounceTimer);
          this._debounceTimer = setTimeout(() => {
            this.pollOnce();
          }, 200);
        });
      } catch {
        // Fallback polling timer stays active
      }
    }
  }

  stop() {
    this.enabled = false;
    this._lastStatSig = null;
    clearTimeout(this._debounceTimer);
    this._debounceTimer = null;
    if (this._watcher) {
      this._watcher.close();
      this._watcher = null;
    }
    if (this._timer) {
      clearInterval(this._timer);
      this._timer = null;
    }
  }

  _computeDbStatSig(dbPath) {
    try {
      const sDb = fs.statSync(dbPath);
      let walSig = "nowal";
      try {
        const sWal = fs.statSync(`${dbPath}-wal`);
        walSig = `${sWal.size}:${sWal.mtimeMs}`;
      } catch {
        // WAL sidecar optional
      }
      return `${sDb.size}:${sDb.mtimeMs}|${walSig}`;
    } catch {
      return null;
    }
  }

  pollOnce() {
    if (!this.enabled) return { status: "OFF", accepted: 0 };

    const bundles = (this.getAllowedBundles?.() || []).map((b) => String(b).trim()).filter(Boolean);
    if (bundles.length === 0) {
      return { status: "NO_ALLOWED_BUNDLES", accepted: 0 };
    }

    const dbPath = this.getDbPath?.();
    if (!dbPath) {
      this._failSafe("Notification reader stopped: unsupported format (DB path missing)");
      return { status: "ERROR", accepted: 0 };
    }

    if (!this._runPythonQuery) {
      const sig = this._computeDbStatSig(dbPath);
      if (sig && sig === this._lastStatSig) {
        return { status: "UNCHANGED", accepted: 0 };
      }
      this._lastStatSig = sig;
    }

    let rows;
    try {
      const sinceDate = Number(this.getLastSeenAppleDate?.() || 0);
      rows = this._readAllowlistedRows(dbPath, bundles, sinceDate);
    } catch (err) {
      this._failSafe(`Notification reader stopped: unsupported format (${err.message})`);
      return { status: "ERROR", accepted: 0 };
    }

    if (!Array.isArray(rows)) {
      this._failSafe("Notification reader stopped: unsupported format (invalid row payload)");
      return { status: "ERROR", accepted: 0 };
    }

    let maxAppleDate = Number(this.getLastSeenAppleDate?.() || 0);
    let accepted = 0;

    for (const row of rows) {
      if (typeof row.deliveredDate === "number" && row.deliveredDate > maxAppleDate) {
        maxAppleDate = row.deliveredDate;
      }
      const body = String(row.body || "").trim();
      if (!body) continue;

      const appPackage = DEFAULT_ALLOWED_BUNDLE_MAP[row.bundleId] || row.bundleId || "com.whatsapp";
      const chatTitle = String(row.title || "WhatsApp").trim() || "WhatsApp";
      const sender = String(row.subtitle || chatTitle).trim() || chatTitle;
      const timestampMs =
        typeof row.deliveredDate === "number" && row.deliveredDate > 0
          ? Math.round((row.deliveredDate + APPLE_EPOCH_OFFSET_SEC) * 1000)
          : Date.now();

      const msg = { appPackage, chatTitle, sender, text: body, timestampMs };

      // Discard non-schedule notifications immediately in memory (never store or log)
      const extraction = this.core.extractEvent(msg, []);
      if (!extraction || !extraction.isPlanRelated || extraction.action === "NONE") {
        continue;
      }

      accepted++;
      this.onScheduleAccepted(msg, extraction);
    }

    if (maxAppleDate > Number(this.getLastSeenAppleDate?.() || 0)) {
      this.setLastSeenAppleDate?.(maxAppleDate);
    }

    return { status: "OK", scanned: rows.length, accepted };
  }

  _failSafe(message) {
    this.stop();
    this.onUnsupportedFailure(message);
  }

  _readAllowlistedRows(dbPath, allowedBundles, sinceAppleDate) {
    if (this._runPythonQuery) {
      return this._runPythonQuery(dbPath, allowedBundles, sinceAppleDate);
    }

    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "stillon-ncread-"));
    const tmpDb = path.join(tmpDir, "db");
    try {
      fs.copyFileSync(dbPath, tmpDb);
      for (const suffix of ["-wal", "-shm"]) {
        const sidecar = `${dbPath}${suffix}`;
        if (fs.existsSync(sidecar)) {
          try {
            fs.copyFileSync(sidecar, `${tmpDb}${suffix}`);
          } catch {
            // Optional WAL sidecar
          }
        }
      }

      const pyScript = [
        "import json, plistlib, sqlite3, sys",
        "db_file, bundles_json, since_str = sys.argv[1], sys.argv[2], sys.argv[3]",
        "bundles = [b.lower() for b in json.loads(bundles_json)]",
        "since_date = float(since_str)",
        "conn = sqlite3.connect(f'file:{db_file}?mode=ro', uri=True)",
        "tables = {r[0] for r in conn.execute(\"SELECT name FROM sqlite_master WHERE type='table'\")}",
        "if 'record' not in tables or 'app' not in tables:",
        "    raise RuntimeError('Missing record/app tables')",
        "placeholders = ','.join(['?'] * len(bundles))",
        "sql = f'SELECT a.identifier, r.delivered_date, r.data FROM record r JOIN app a ON r.app_id = a.app_id WHERE LOWER(a.identifier) IN ({placeholders}) AND r.delivered_date > ? ORDER BY r.delivered_date ASC LIMIT 50'",
        "rows = conn.execute(sql, [*bundles, since_date]).fetchall()",
        "out = []",
        "for bundle_id, delivered_date, blob in rows:",
        "    if not blob: continue",
        "    pl = plistlib.loads(blob)",
        "    if not isinstance(pl, dict): raise RuntimeError('Unexpected plist structure')",
        "    req = pl.get('req', {})",
        "    if not isinstance(req, dict): req = {}",
        "    body = req.get('body') or pl.get('body') or ''",
        "    title = req.get('titl') or pl.get('titl') or bundle_id",
        "    subt = req.get('subt') or pl.get('subt') or ''",
        "    out.append({'bundleId': bundle_id, 'deliveredDate': float(delivered_date or 0), 'title': str(title), 'subtitle': str(subt), 'body': str(body)})",
        "print(json.dumps(out))",
      ].join("\n");

      const stdout = execFileSync(
        "/usr/bin/python3",
        ["-c", pyScript, tmpDb, JSON.stringify(allowedBundles), String(sinceAppleDate)],
        { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }
      ).trim();
      return JSON.parse(stdout);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  }
}
