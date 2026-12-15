import crypto from "node:crypto";

export function formatOutcomeNotification(outcome, st, core) {
  if (!outcome || outcome.kind === "IGNORED" || outcome.kind === "DUPLICATE") {
    return null;
  }
  if (outcome.kind === "REVIEW") {
    return {
      title: "Needs Review",
      body: outcome.label?.replace(/^Needs review:\s*/i, "") || "Uncertain schedule update awaiting confirmation",
    };
  }
  const commitment = st.commitments.find((c) => c.id === outcome.commitmentId);
  if (!commitment) {
    return { title: "StillOn Updated", body: outcome.label || "Schedule updated" };
  }
  if (outcome.kind === "CREATED") {
    const sched = core.formatSchedule(commitment.dateIso, commitment.time24, commitment.venue);
    return {
      title: `New: ${commitment.title}`,
      body: sched === "TBD" ? commitment.chatLabel : `${sched} • ${commitment.chatLabel}`,
    };
  }
  if (outcome.kind === "UPDATED") {
    if (commitment.status === "CANCELLED") {
      return {
        title: `Cancelled: ${commitment.title}`,
        body: commitment.lastChangedSummary || `${commitment.chatLabel}`,
      };
    }
    return {
      title: commitment.title,
      body: commitment.lastChangedSummary || "Schedule updated",
    };
  }
  return null;
}

export class ClipboardWatcher {
  constructor({
    core,
    readClipboardText,
    getChatLabel,
    onScheduleAccepted,
    onError,
    pollIntervalMs = 900,
    maxTextLength = 1500,
  }) {
    this.core = core;
    this.readClipboardText = readClipboardText;
    this.getChatLabel = getChatLabel;
    this.onScheduleAccepted = onScheduleAccepted;
    this.onError = onError || (() => {});
    this.pollIntervalMs = pollIntervalMs;
    this.maxTextLength = maxTextLength;

    this.enabled = false;
    this._timer = null;
    this._lastRawHash = null;
  }

  start({ seedCurrent = true } = {}) {
    if (this.enabled) return;
    this.enabled = true;
    if (seedCurrent) {
      try {
        const current = String(this.readClipboardText() || "").trim();
        this._lastRawHash = current
          ? crypto.createHash("sha256").update(current).digest("hex")
          : null;
      } catch {
        this._lastRawHash = null;
      }
    }
    this._timer = setInterval(() => {
      this.pollOnce();
    }, this.pollIntervalMs);
    this._timer.unref?.();
  }

  stop() {
    this.enabled = false;
    if (this._timer) {
      clearInterval(this._timer);
      this._timer = null;
    }
    this._lastRawHash = null;
  }

  pollOnce(nowMs = Date.now()) {
    // Hard privacy rule: when OFF, NEVER read the clipboard.
    if (!this.enabled) return { status: "OFF" };

    let raw = "";
    try {
      raw = String(this.readClipboardText() || "").trim();
    } catch (err) {
      this.onError(err);
      return { status: "ERROR" };
    }
    if (!raw) return { status: "EMPTY" };

    const rawHash = crypto.createHash("sha256").update(raw).digest("hex");
    if (rawHash === this._lastRawHash) {
      return { status: "UNCHANGED" };
    }
    this._lastRawHash = rawHash;

    const clipped = raw.slice(0, this.maxTextLength);
    const chatTitle = String(this.getChatLabel?.() || "Clipboard").trim() || "Clipboard";
    const candidateMessage = {
      appPackage: "com.stillon.clipboard",
      chatTitle,
      sender: "Clipboard",
      text: clipped,
      timestampMs: nowMs,
    };

    // Inspect in memory first: non-schedule text must be discarded IMMEDIATELY, never stored or logged.
    const extraction = this.core.extractEvent(candidateMessage, []);
    if (!extraction || !extraction.isPlanRelated || extraction.action === "NONE") {
      return { status: "DISCARDED_NON_SCHEDULE" };
    }

    this.onScheduleAccepted(candidateMessage, extraction);
    return { status: "SCHEDULE_MATCH", extraction };
  }
}
