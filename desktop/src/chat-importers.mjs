import fs from "node:fs";
import path from "node:path";
import AdmZip from "adm-zip";

const IOS_DATE_PREFIX = /^([\u200E\u200F]*\[)(\d{1,4})[/-](\d{1,2})[/-](\d{2,4})(,\s*)/;
const AND_DATE_PREFIX = /^([\u200E\u200F]*)(\d{1,4})[/-](\d{1,2})[/-](\d{2,4})(,\s*)/;

/**
 * Normalizes mixed or ambiguous mm/dd/yy vs dd/mm/yy WhatsApp export dates to
 * unambiguous YYYY-MM-DD before handing off to the shared StillOnCore parser.
 */
export function normalizeExportDateOrder(rawText) {
  const lines = String(rawText || "").replace(/\r\n/g, "\n").replace(/\r/g, "\n").split("\n");
  let dmyVotes = 0;
  let mdyVotes = 0;

  for (const line of lines) {
    const m = IOS_DATE_PREFIX.exec(line) || AND_DATE_PREFIX.exec(line);
    if (!m) continue;
    const a = Number(m[2]);
    const b = Number(m[3]);
    if (a >= 1000) continue; // already YYYY-MM-DD
    if (a > 12 && b <= 12) dmyVotes++;
    else if (b > 12 && a <= 12) mdyVotes++;
  }

  const order = mdyVotes > dmyVotes ? "MDY" : "DMY";
  return lines
    .map((line) => {
      const m = IOS_DATE_PREFIX.exec(line) || AND_DATE_PREFIX.exec(line);
      if (!m) return line;
      const [full, prefix, rawA, rawB, rawC, sep] = m;
      const a = Number(rawA);
      const b = Number(rawB);
      let c = Number(rawC);
      if (a >= 1000) return line;
      if (c < 100) c += 2000;
      const [month, day] =
        a > 12 ? [b, a] : b > 12 ? [a, b] : order === "MDY" ? [a, b] : [b, a];
      const iso = `${String(c).padStart(4, "0")}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
      return `${prefix}${iso}${sep}${line.slice(full.length)}`;
    })
    .join("\n");
}

export function extractTelegramMessageText(textField) {
  if (typeof textField === "string") return textField.trim();
  if (Array.isArray(textField)) {
    return textField
      .map((part) => (typeof part === "string" ? part : part && typeof part.text === "string" ? part.text : ""))
      .join("")
      .trim();
  }
  return "";
}

export function parseTelegramJsonExport(rawJson, { fallbackChatTitle = "Telegram Export" } = {}) {
  const data = JSON.parse(rawJson);
  const chatTitle = String(data?.name || fallbackChatTitle).trim() || fallbackChatTitle;
  const rows = Array.isArray(data?.messages) ? data.messages : [];
  const messages = [];

  for (const row of rows) {
    if (!row || row.type !== "message") continue;
    const text = extractTelegramMessageText(row.text);
    if (!text) continue;
    const sender = String(row.from || row.actor || chatTitle).trim() || chatTitle;
    let timestampMs = NaN;
    if (row.date_unixtime) {
      const sec = Number(row.date_unixtime);
      if (Number.isFinite(sec)) timestampMs = sec * 1000;
    }
    if (!Number.isFinite(timestampMs) && row.date) {
      const parsed = Date.parse(row.date);
      if (Number.isFinite(parsed)) timestampMs = parsed;
    }
    if (!Number.isFinite(timestampMs)) timestampMs = Date.now();

    messages.push({
      appPackage: "org.telegram.messenger",
      chatTitle,
      sender,
      text,
      timestampMs,
    });
  }

  messages.sort((a, b) => a.timestampMs - b.timestampMs);
  return { chatTitle, messages };
}

export function parseWhatsAppZipBuffer(zipBuffer, zipFileName, core) {
  const zip = new AdmZip(zipBuffer);
  const entries = zip
    .getEntries()
    .filter(
      (entry) =>
        !entry.isDirectory &&
        !entry.entryName.startsWith("__MACOSX") &&
        entry.entryName.toLowerCase().endsWith(".txt")
    );

  const fallbackChat =
    core
      .inferChatLabelFromFilename(zipFileName)
      ?.replace(/^WhatsApp Chat\s*-\s*/i, "") || "WhatsApp Export";

  const combined = [];
  for (const entry of entries) {
    const rawText = entry.getData().toString("utf8");
    const entryChat =
      core.inferChatLabelFromFilename(path.basename(entry.entryName)) || fallbackChat;
    const normalized = normalizeExportDateOrder(rawText);
    const batch = core.parseRealChatTranscript(normalized, {
      chatTitle: entryChat,
      appPackage: "com.whatsapp",
    });
    combined.push(...batch.messages);
  }
  combined.sort((a, b) => a.timestampMs - b.timestampMs);
  return { chatTitle: fallbackChat, messages: combined };
}

export function importMessagesIntoState(st, messages, core, { autoAllowChat = true } = {}) {
  let created = 0;
  let updated = 0;
  let reviews = 0;
  let duplicates = 0;
  let ignored = 0;

  for (const msg of messages) {
    if (autoAllowChat) {
      st.enabledApps.add(msg.appPackage);
      if (!st.allowedChats.some((c) => c.toLowerCase() === msg.chatTitle.toLowerCase())) {
        st.allowedChats.push(msg.chatTitle);
      }
    }
    const out = core.processIncomingMessageOnState(st, msg);
    if (out.kind === "CREATED") created++;
    else if (out.kind === "UPDATED") updated++;
    else if (out.kind === "REVIEW") reviews++;
    else if (out.kind === "DUPLICATE") duplicates++;
    else ignored++;
  }

  return {
    total: messages.length,
    created,
    updated,
    reviews,
    duplicates,
    ignored,
  };
}

export function importExportFileSync(filePath, st, core, { autoAllowChat = true } = {}) {
  const ext = path.extname(filePath).toLowerCase();
  const baseName = path.basename(filePath);
  if (ext === ".txt") {
    const raw = fs.readFileSync(filePath, "utf8");
    const chatTitle =
      core
        .inferChatLabelFromFilename(baseName)
        ?.replace(/^WhatsApp Chat\s*-\s*/i, "") || "WhatsApp Export";
    const normalized = normalizeExportDateOrder(raw);
    const batch = core.parseRealChatTranscript(normalized, {
      chatTitle,
      appPackage: "com.whatsapp",
    });
    const stats = importMessagesIntoState(st, batch.messages, core, { autoAllowChat });
    return { chatTitle, ...stats };
  }
  if (ext === ".zip") {
    const buf = fs.readFileSync(filePath);
    const { chatTitle, messages } = parseWhatsAppZipBuffer(buf, baseName, core);
    const stats = importMessagesIntoState(st, messages, core, { autoAllowChat });
    return { chatTitle, ...stats };
  }
  if (ext === ".json") {
    const raw = fs.readFileSync(filePath, "utf8");
    const { chatTitle, messages } = parseTelegramJsonExport(raw, {
      fallbackChatTitle: path.basename(filePath, ".json"),
    });
    const stats = importMessagesIntoState(st, messages, core, { autoAllowChat });
    return { chatTitle, ...stats };
  }
  return { chatTitle: baseName, total: 0, created: 0, updated: 0, reviews: 0, duplicates: 0, ignored: 0 };
}
