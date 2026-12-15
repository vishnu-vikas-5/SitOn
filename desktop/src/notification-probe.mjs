import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { execFileSync } from "node:child_process";

export function detectMacOsVersion() {
  try {
    return execFileSync("/usr/bin/sw_vers", ["-productVersion"], { encoding: "utf8" }).trim();
  } catch {
    return `${process.platform}-${os.release()}`;
  }
}

export function getNotificationDbCandidates() {
  const home = os.homedir();
  const candidates = [
    path.join(home, "Library", "Group Containers", "group.com.apple.usernoted", "db2", "db"),
  ];
  try {
    const darwinDir = execFileSync("/usr/bin/getconf", ["DARWIN_USER_DIR"], { encoding: "utf8" }).trim();
    if (darwinDir) {
      candidates.push(path.join(darwinDir, "com.apple.notificationcenter", "db2", "db"));
    }
  } catch {
    // DARWIN_USER_DIR unavailable
  }
  return candidates;
}

/**
 * Strictly read-only Step 3.0 feasibility probe.
 * Copies candidate DB to an ephemeral temp directory only if readable, inspects binary plist payloads,
 * and deletes temp copies in `finally`. Never locks or writes to the live notification store.
 */
export function runNotificationStoreProbe() {
  const macOsVersion = detectMacOsVersion();
  const candidates = getNotificationDbCandidates();

  let dbPathFound = null;
  let permissionBlockedPath = null;

  for (const candidate of candidates) {
    try {
      fs.accessSync(candidate, fs.constants.R_OK);
      dbPathFound = candidate;
      break;
    } catch (err) {
      if (err && (err.code === "EPERM" || err.code === "EACCES")) {
        permissionBlockedPath = candidate;
        break;
      }
      // Check parent directory EPERM too (e.g. group.com.apple.usernoted/db2 on macOS 15+)
      try {
        fs.readdirSync(path.dirname(candidate));
      } catch (dirErr) {
        if (dirErr && (dirErr.code === "EPERM" || dirErr.code === "EACCES")) {
          permissionBlockedPath = candidate;
          break;
        }
      }
    }
  }

  if (!dbPathFound && permissionBlockedPath) {
    return {
      macOsVersion,
      dbPathFound: permissionBlockedPath,
      candidatePathsChecked: candidates,
      fdaGranted: false,
      recordCount: 0,
      whatsappRowCount: 0,
      whatsappTextPresent: false,
      decodingSupported: false,
      supported: false,
      reason: `Full Disk Access not granted (EPERM accessing ${permissionBlockedPath}). Part 3 disabled per Step 3.0.`,
    };
  }

  if (!dbPathFound) {
    return {
      macOsVersion,
      dbPathFound: null,
      candidatePathsChecked: candidates,
      fdaGranted: false,
      recordCount: 0,
      whatsappRowCount: 0,
      whatsappTextPresent: false,
      decodingSupported: false,
      supported: false,
      reason: `No macOS notification DB found at checked paths on macOS ${macOsVersion}.`,
    };
  }

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "stillon-ncprobe-"));
  const tmpDb = path.join(tmpDir, "db");
  try {
    fs.copyFileSync(dbPathFound, tmpDb);
    for (const suffix of ["-wal", "-shm"]) {
      const sidecar = `${dbPathFound}${suffix}`;
      if (fs.existsSync(sidecar)) {
        try {
          fs.copyFileSync(sidecar, `${tmpDb}${suffix}`);
        } catch {
          // Non-fatal if WAL not readable
        }
      }
    }

    const pyScript = [
      "import json, plistlib, sqlite3, sys",
      "conn = sqlite3.connect(f'file:{sys.argv[1]}?mode=ro', uri=True)",
      "tables = [r[0] for r in conn.execute(\"SELECT name FROM sqlite_master WHERE type='table'\")]",
      "if 'record' not in tables:",
      "    print(json.dumps({'ok': False, 'reason': 'No record table in notification db', 'recordCount': 0, 'whatsappRowCount': 0, 'whatsappTextPresent': False, 'decodingSupported': False}))",
      "    sys.exit(0)",
      "has_app = 'app' in tables",
      "total = conn.execute('SELECT COUNT(*) FROM record').fetchone()[0]",
      "wa_rows = []",
      "if has_app:",
      "    wa_rows = conn.execute(\"SELECT r.data FROM record r JOIN app a ON r.app_id = a.app_id WHERE LOWER(a.identifier) LIKE '%whatsapp%' ORDER BY r.delivered_date DESC LIMIT 10\").fetchall()",
      "else:",
      "    wa_rows = conn.execute('SELECT data FROM record ORDER BY ROWID DESC LIMIT 20').fetchall()",
      "decoded_any = False",
      "text_present = False",
      "for (blob,) in wa_rows:",
      "    if not blob: continue",
      "    try:",
      "        pl = plistlib.loads(blob)",
      "        decoded_any = True",
      "        req = pl.get('req', {}) if isinstance(pl, dict) else {}",
      "        body = req.get('body') or req.get('titl') or pl.get('body') if isinstance(req, dict) else None",
      "        if isinstance(body, str) and body.strip(): text_present = True",
      "    except Exception:",
      "        pass",
      "print(json.dumps({'ok': True, 'recordCount': total, 'whatsappRowCount': len(wa_rows), 'whatsappTextPresent': text_present, 'decodingSupported': decoded_any}))",
    ].join("\n");

    const out = execFileSync("/usr/bin/python3", ["-c", pyScript, tmpDb], { encoding: "utf8" }).trim();
    const res = JSON.parse(out);
    const supported = Boolean(res.ok && res.decodingSupported && res.whatsappTextPresent);
    return {
      macOsVersion,
      dbPathFound,
      candidatePathsChecked: candidates,
      fdaGranted: true,
      recordCount: res.recordCount || 0,
      whatsappRowCount: res.whatsappRowCount || 0,
      whatsappTextPresent: Boolean(res.whatsappTextPresent),
      decodingSupported: Boolean(res.decodingSupported),
      supported,
      reason: supported
        ? "Notification DB readable and WhatsApp preview text verified."
        : !res.decodingSupported
          ? "DB readable, but no binary plist record could be decoded (schema unsupported or empty)."
          : "DB readable, but WhatsApp notification body text was missing (check WhatsApp notification preview settings).",
    };
  } catch (err) {
    return {
      macOsVersion,
      dbPathFound,
      candidatePathsChecked: candidates,
      fdaGranted: false,
      recordCount: 0,
      whatsappRowCount: 0,
      whatsappTextPresent: false,
      decodingSupported: false,
      supported: false,
      reason: `Read-only probe failed safely: ${err.message}`,
    };
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
}
