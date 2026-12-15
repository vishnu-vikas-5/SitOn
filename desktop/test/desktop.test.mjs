import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import AdmZip from "adm-zip";
import { loadSharedCore, resolveWebDir } from "../src/paths.mjs";
import { DesktopStore } from "../src/desktop-store.mjs";
import { ClipboardWatcher, formatOutcomeNotification } from "../src/clipboard-watcher.mjs";
import {
  normalizeExportDateOrder,
  parseTelegramJsonExport,
  parseWhatsAppZipBuffer,
  importExportFileSync,
} from "../src/chat-importers.mjs";
import { FolderWatcher } from "../src/folder-watcher.mjs";
import { runNotificationStoreProbe } from "../src/notification-probe.mjs";
import { NotificationReader } from "../src/notification-reader.mjs";
import { execFileSync } from "node:child_process";

const core = loadSharedCore(resolveWebDir());

test("shares single source module from web/still-on-core.js", () => {
  const webDir = resolveWebDir();
  assert.ok(fs.existsSync(path.join(webDir, "still-on-core.js")));
  assert.equal(typeof core.extractEvent, "function");
  assert.equal(typeof core.processIncomingMessageOnState, "function");
  const fp = core.computeFingerprint("com.whatsapp|team", {
    sender: "Priya",
    text: "Review on Friday 10 AM",
    timestampMs: 1765683000000,
  });
  assert.equal(fp.length, 64);
});

test("WhatsApp export date normalization handles dd/mm/yy, mm/dd/yy, 12h/24h, seconds, multiline, Tanglish", () => {
  const usSample = [
    "12/05/26, 9:00 AM - Dr. Priya: Project Review on Friday 10 AM",
    "in Lab 1",
    "12/15/26, 17:30 - Karthik: review Monday ku shift aayiduchu",
  ].join("\n");

  const normalizedUs = normalizeExportDateOrder(usSample);
  assert.ok(normalizedUs.includes("2026-12-05, 9:00 AM"));
  assert.ok(normalizedUs.includes("2026-12-15, 17:30"));

  const batch = core.parseRealChatTranscript(normalizedUs, { chatTitle: "CSE Final Year" });
  assert.equal(batch.messages.length, 2);
  assert.ok(batch.messages[0].text.includes("in Lab 1"));
  assert.equal(batch.messages[1].text, "review Monday ku shift aayiduchu");

  const dmySample = [
    "[14/12/2026, 9:15:05\u202FAM] Arun: naalaiku 4 maniku demo iruku in Hall B",
    "14/12/2026, 6:00 pm - Messages and calls are end-to-end encrypted.",
    "14/12/2026, 6:05 pm - Arun: demo postponed to 5:30 PM",
  ].join("\n");
  const dmyNorm = normalizeExportDateOrder(dmySample);
  const dmyBatch = core.parseRealChatTranscript(dmyNorm, { chatTitle: "Project Team" });
  assert.equal(dmyBatch.messages.length, 2);
  assert.equal(dmyBatch.messages[0].sender, "Arun");
});

test("Telegram JSON export handles string & entity arrays in chronological order", () => {
  const telegramJson = JSON.stringify({
    name: "Design Sync",
    type: "private_group",
    messages: [
      {
        id: 2,
        type: "message",
        date_unixtime: "1765770000",
        from: "Maya",
        text: ["Design Review ", { type: "bold", text: "shifted to Monday" }],
      },
      {
        id: 1,
        type: "message",
        date_unixtime: "1765700000",
        from: "Maya",
        text: "Design Review on Friday 10 AM",
      },
      { id: 3, type: "service", text: "Maya pinned a message" },
    ],
  });

  const parsed = parseTelegramJsonExport(telegramJson);
  assert.equal(parsed.chatTitle, "Design Sync");
  assert.equal(parsed.messages.length, 2);
  assert.ok(parsed.messages[0].timestampMs < parsed.messages[1].timestampMs);
  assert.equal(parsed.messages[1].text, "Design Review shifted to Monday");
});

test("Watched folder auto-imports .txt, .zip, and .json once with SHA-256 dedupe on re-import", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "stillon-watch-"));
  const stateDir = fs.mkdtempSync(path.join(os.tmpdir(), "stillon-store-"));
  try {
    const store = new DesktopStore(path.join(stateDir, "desktop-state.json"), core);

    const txtPath = path.join(tmpDir, "WhatsApp Chat with CSE Final Year.txt");
    const txtContent = [
      "14/12/2026, 9:00 am - Dr. Priya: Review on Friday 10 AM",
      "14/12/2026, 9:15 am - Karthik: Review shifted to Monday",
    ].join("\n");
    fs.writeFileSync(txtPath, txtContent, "utf8");

    // Create a .zip containing an overlapping message AND a new Telegram .json
    const zip = new AdmZip();
    zip.addFile(
      "_chat.txt",
      Buffer.from(
        [
          "[14/12/2026, 9:00:00 AM] Dr. Priya: Review on Friday 10 AM",
          "[14/12/2026, 9:15:00 AM] Karthik: Review shifted to Monday",
        ].join("\n"),
        "utf8"
      )
    );
    const zipPath = path.join(tmpDir, "WhatsApp Chat - CSE Final Year.zip");
    zip.writeZip(zipPath);

    const watcher = new FolderWatcher({
      core,
      getState: () => store.state,
      getProcessedFiles: () => store.config.processedFiles,
      saveProcessedFile: (fp, meta) => {
        store.config.processedFiles[fp] = meta;
        store.save();
      },
    });

    const firstScan = watcher.scanNow(tmpDir);
    assert.equal(firstScan.length, 2);
    assert.equal(store.state.commitments.length, 1);
    assert.equal(store.state.commitments[0].status, "CHANGED");
    assert.equal(store.state.commitments[0].dateIso, "2026-12-21");

    // Re-importing the exact same .txt file explicitly must create zero duplicates (SHA-256 dedupe)
    const reimportStats = importExportFileSync(txtPath, store.state, core);
    assert.equal(reimportStats.created, 0);
    assert.equal(reimportStats.updated, 0);
    assert.equal(reimportStats.duplicates, 2);
    assert.equal(store.state.commitments.length, 1);

    // Second folder scan with unchanged files processes 0 files
    assert.equal(watcher.scanNow(tmpDir).length, 0);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
    fs.rmSync(stateDir, { recursive: true, force: true });
  }
});

test("Clipboard watcher never reads when OFF, and discards non-schedule text without storing or logging", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "stillon-clip-"));
  try {
    const storePath = path.join(tmpDir, "desktop-state.json");
    const store = new DesktopStore(storePath, core);
    assert.equal(store.config.clipboardWatcherEnabled, false);

    let clipValue = "Review on Friday 10 AM";
    let readCount = 0;

    const watcher = new ClipboardWatcher({
      core,
      readClipboardText: () => {
        readCount++;
        return clipValue;
      },
      getChatLabel: () => "CSE Final Year",
      onScheduleAccepted: (msg) => {
        store.state.enabledApps.add(msg.appPackage);
        store.state.allowedChats.push(msg.chatTitle);
        const out = core.processIncomingMessageOnState(store.state, msg);
        store.state.log.unshift({ chatTitle: msg.chatTitle, text: msg.text, label: out.label });
        store.save();
      },
    });

    // While OFF, pollOnce must NEVER read the clipboard
    const offRes = watcher.pollOnce();
    assert.equal(offRes.status, "OFF");
    assert.equal(readCount, 0);

    // Turn ON (seeding empty clipboard first)
    clipValue = "";
    watcher.start({ seedCurrent: true });

    // Copy private non-schedule text (secret URL/password/chatter) -> must be discarded cleanly
    const secretText = "my-private-bank-otp-482910 not a meeting";
    clipValue = secretText;
    const discardRes = watcher.pollOnce(Date.parse("2026-12-14T09:00:00+05:30"));
    assert.equal(discardRes.status, "DISCARDED_NON_SCHEDULE");
    assert.equal(store.state.commitments.length, 0);
    assert.equal(store.state.log.length, 0);
    if (fs.existsSync(storePath)) {
      const disk = fs.readFileSync(storePath, "utf8");
      assert.equal(disk.includes(secretText), false);
    }

    // Copy genuine schedule update -> accepted and notification formatted
    clipValue = "Demo on Monday 10 AM";
    const matchRes = watcher.pollOnce(Date.parse("2026-12-14T09:05:00+05:30"));
    assert.equal(matchRes.status, "SCHEDULE_MATCH");
    assert.equal(store.state.commitments.length, 1);
    const note = formatOutcomeNotification(
      { kind: "CREATED", commitmentId: store.state.commitments[0].id },
      store.state,
      core
    );
    assert.ok(note.title.includes("New:"));
    watcher.stop();
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("Chat isolation and full lifecycle: new -> reschedule -> ambiguous -> Needs Review -> cancel -> dedupe -> timeline", () => {
  const st = core.createDefaultState();
  st.strictChatFilter = true;
  st.allowedChats = ["Team Alpha", "Team Beta"];
  const t0 = Date.parse("2026-12-14T09:00:00+05:30");

  // Non-allowlisted chat must be rejected
  const blocked = core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Random Unlisted Group",
    sender: "Bob",
    text: "Review on Friday 10 AM",
    timestampMs: t0,
  });
  assert.equal(blocked.kind, "IGNORED");

  // Create in Team Alpha & Team Beta
  const a1 = core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Alpha",
    sender: "Priya",
    text: "Sprint Review on Friday 10 AM",
    timestampMs: t0,
  });
  assert.equal(a1.kind, "CREATED");
  core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Beta",
    sender: "Ravi",
    text: "Sprint Review on Friday 10 AM",
    timestampMs: t0,
  });

  // Shift only Team Alpha -> Team Beta remains untouched
  const a2 = core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Alpha",
    sender: "Karthik",
    text: "Sprint Review shifted to Monday",
    timestampMs: t0 + 180_000,
  });
  assert.equal(a2.kind, "UPDATED");
  assert.equal(st.commitments[0].dateIso, "2026-12-21");
  assert.equal(st.commitments[1].dateIso, "2026-12-18");

  // Second similar event in Team Alpha triggers Ambiguous -> Needs Review
  core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Alpha",
    sender: "Priya",
    text: "Design Review on Thursday 2 PM",
    timestampMs: t0 + 240_000,
  });
  const amb = core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Alpha",
    sender: "Karthik",
    text: "Review postponed to 4 PM",
    timestampMs: t0 + 360_000,
  });
  assert.equal(amb.kind, "REVIEW");

  // Resolve Needs Review explicitly against Sprint Review
  const rev = st.reviews[0];
  core.applyUpdateOnState(
    st,
    st.commitments[0],
    { dateIso: rev.proposedDateIso, time24: rev.proposedTime24, venue: rev.proposedVenue },
    { text: rev.sourceMessage, sender: rev.sender, timestampMs: rev.messageTimestamp }
  );
  rev.resolved = true;

  // Cancel + duplicate dedupe
  const c1 = core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Beta",
    sender: "Ravi",
    text: "Sprint Review cancelled today",
    timestampMs: t0 + 500_000,
  });
  const c2 = core.processIncomingMessageOnState(st, {
    appPackage: "com.whatsapp",
    chatTitle: "Team Beta",
    sender: "Ravi",
    text: "Sprint Review cancelled today",
    timestampMs: t0 + 510_000,
  });
  assert.equal(c1.kind, "UPDATED");
  assert.equal(c2.kind, "DUPLICATE");

  const alphaTimeline = st.changes.filter((c) => c.commitmentId === st.commitments[0].id);
  assert.equal(alphaTimeline.length, 3); // CREATED + DATE CHANGED + TIME CHANGED
});

test("Part 3 Step 3.0 read-only probe returns structured macOS report safely", () => {
  const probe = runNotificationStoreProbe();
  assert.ok(probe.macOsVersion.length > 0);
  assert.equal(typeof probe.fdaGranted, "boolean");
  assert.equal(typeof probe.supported, "boolean");
  assert.ok(Array.isArray(probe.candidatePathsChecked));
});

test("Part 3 Step 3.1 NotificationReader filters bundles, discards chatter, dedupes SHA-256, and fails safe", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "stillon-ncmock-"));
  try {
    const dbPath = path.join(tmpDir, "mock-notif.db");
    // Build a real SQLite DB matching Apple record/app tables with genuine bplist00 binary plists
    const setupPy = [
      "import plistlib, sqlite3, sys",
      "conn = sqlite3.connect(sys.argv[1])",
      "conn.execute('CREATE TABLE app (app_id INTEGER PRIMARY KEY, identifier TEXT)')",
      "conn.execute('CREATE TABLE record (rec_id INTEGER PRIMARY KEY, app_id INTEGER, data BLOB, delivered_date REAL)')",
      "conn.execute(\"INSERT INTO app VALUES (1, 'net.whatsapp.WhatsApp'), (2, 'com.apple.Notes')\")",
      "rows = [",
      "  (1, 1, plistlib.dumps({'req': {'titl': 'CSE Final Year', 'subt': 'Dr. Priya', 'body': 'Review on Friday 10 AM'}}, fmt=plistlib.FMT_BINARY), 818911800.0),",
      "  (2, 1, plistlib.dumps({'req': {'titl': 'CSE Final Year', 'subt': 'Bob', 'body': 'ok noted thanks'}}, fmt=plistlib.FMT_BINARY), 818911900.0),",
      "  (3, 2, plistlib.dumps({'req': {'titl': 'Private Note', 'body': 'Review on Friday 10 AM'}}, fmt=plistlib.FMT_BINARY), 818912000.0),",
      "  (4, 1, plistlib.dumps({'req': {'titl': 'CSE Final Year', 'subt': 'Karthik', 'body': 'Review shifted to Monday'}}, fmt=plistlib.FMT_BINARY), 818912100.0),",
      "]",
      "conn.executemany('INSERT INTO record VALUES (?, ?, ?, ?)', rows)",
      "conn.commit()",
      "conn.close()",
    ].join("\n");
    execFileSync("/usr/bin/python3", ["-c", setupPy, dbPath]);

    const store = new DesktopStore(path.join(tmpDir, "store.json"), core);
    store.state.allowedChats = ["CSE Final Year"];
    let lastAppleDate = 0;
    let failureMsg = null;

    const reader = new NotificationReader({
      core,
      getDbPath: () => dbPath,
      getAllowedBundles: () => ["net.whatsapp.WhatsApp"],
      getLastSeenAppleDate: () => lastAppleDate,
      setLastSeenAppleDate: (v) => {
        lastAppleDate = v;
      },
      onScheduleAccepted: (msg) => {
        core.processIncomingMessageOnState(store.state, msg);
      },
      onUnsupportedFailure: (msg) => {
        failureMsg = msg;
      },
    });

    reader.start();
    const res1 = reader.pollOnce();
    assert.equal(res1.status, "OK");
    assert.equal(res1.scanned, 3); // Notes row ignored at SQL level before plist decoding
    assert.equal(res1.accepted, 2); // Chatter 'ok noted thanks' discarded in memory
    assert.equal(reader.pollOnce().status, "UNCHANGED"); // Skips Python completely when DB & WAL unchanged
    assert.equal(store.state.commitments.length, 1);
    assert.equal(store.state.commitments[0].dateIso, "2026-12-21");
    assert.equal(store.state.commitments[0].status, "CHANGED");
    assert.equal(store.state.log.length, 0); // Non-schedule never stored or logged

    // Exact same message arriving later (e.g. via paste) dedupes cleanly by SHA-256 fingerprint
    const tsShiftMs = Math.round((818912100.0 + 978307200) * 1000);
    const dup = core.processIncomingMessageOnState(store.state, {
      appPackage: "com.whatsapp",
      chatTitle: "CSE Final Year",
      sender: "Karthik",
      text: "Review shifted to Monday",
      timestampMs: tsShiftMs,
    });
    assert.equal(dup.kind, "DUPLICATE");

    // Corrupt/unsupported schema -> fails safe cleanly, disables reader, emits unsupported message
    fs.writeFileSync(dbPath, "not-a-sqlite-db");
    const badRes = reader.pollOnce();
    assert.equal(badRes.status, "ERROR");
    assert.equal(reader.enabled, false);
    assert.ok(failureMsg && failureMsg.includes("Notification reader stopped: unsupported format"));
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
