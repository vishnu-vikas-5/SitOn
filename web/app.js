// StillOn Offline Web App & Testable Core Engine
// Exact parity with Kotlin RuleBasedEventExtractor + CommitmentPipeline

(function () {
  "use strict";

  const STORAGE_KEY = "stillon_web_state_v1";
  const STATE_VERSION = 1;

  const APP_LABELS = {
    "com.whatsapp": "WhatsApp",
    "com.whatsapp.w4b": "WhatsApp Business",
    "com.google.android.apps.messaging": "Messages",
    "org.telegram.messenger": "Telegram",
    "com.Slack": "Slack",
  };

  const DEFAULT_ENABLED_APPS = [
    "com.whatsapp",
    "com.google.android.apps.messaging",
    "org.telegram.messenger",
    "com.Slack",
  ];

  const DEFAULT_ALLOWED_CHATS = ["CSE Final Year", "Project Team", "Lab Group", "Standup"];

  // --- Rule-Based Event Extractor (mirrors Kotlin RuleBasedEventExtractor) ---
  const EXACT_CHATTER = new Set([
    "ok", "okay", "k", "kk", "noted", "thanks", "thank you", "thx",
    "gm", "good morning", "gn", "good night", "haha", "lol", "cool", "sure", "done", "sent",
  ]);

  const GENERIC_PRONOUNS = new Set(["it", "this", "that", "same", "update", "plan"]);

  const EDITED_SUFFIX_PATTERN = /\s*(?:\(edited\)|\[edited\])\s*$/i;
  const DELETED_MESSAGE_PATTERNS = [
    /\bthis message was deleted\b/i,
    /\byou deleted this message\b/i,
    /\bthis message was removed\b/i,
    /^message deleted$/i,
  ];

  const CANCEL_PATTERNS = [
    /\b(cancel+|canceled|cancelled|called off|call off|scrapped|dropped)\b/i,
    /\bno\s+(review|meeting|class|lab|session|standup|demo|lecture|practice)\b/i,
    /\bnot happening\b/i,
    /\bcancel\s*(aayiduchu|ayiduchu|aachu|pannitanga|pannitaanga|agiduchu|panrom)\b/i,
  ];

  const CHANGE_PATTERNS = [
    /\b(shift|shifted|postpone|postponed|prepone|preponed|reschedule|rescheduled|reinstated|back on|move|moved|extend|extended|push|pushed|delay|delayed|update|updated|change|changed)\b/i,
    /\b(instead of|now at|now on|new time|new date|new venue|changed to|moved to|shifted to)\b/i,
    /\b(shift\s*(aayiduchu|ayiduchu|aachu|pannitanga|pannitaanga)|postpone\s*(aayiduchu|aachu)|extend\s*(aayiduchu|aachu)|maathitanga|maathitaanga|mathitanga|late aagum)\b/i,
  ];

  const UNCERTAINTY_PATTERNS = [
    /\b(maybe|might|probably|tentative|not sure|unsure|let's see|depends|if possible|could be)\b/i,
    /\b(theriyala|paakalam|parpom)\b/i,
  ];

  const VAGUE_TIME_PATTERNS = [/\b(later|sometime|next week|evening|afternoon|morning|soon)\b/i];
  const QUESTION_START_PATTERN = /^(is|are|was|were|will|can|could|should|what time|when is|where is|did|do)\b/i;

  const EVENT_KEYWORDS = [
    /\b(review|meeting|meet|sync|standup|demo|viva|exam|test|quiz|submission|deadline|class|lecture|lab|workshop|seminar|interview|call|session|presentation|practice|rehearsal|match|dinner|lunch|coffee|appointment|hackathon|pitch|sprint|retro|panel|briefing|orientation|training)\b/i,
  ];

  const WEEKDAYS = {
    sun: 0, sunday: 0,
    mon: 1, monday: 1,
    tue: 2, tues: 2, tuesday: 2,
    wed: 3, wednesday: 3,
    thu: 4, thurs: 4, thursday: 4,
    fri: 5, friday: 5,
    sat: 6, saturday: 6,
  };

  const MONTHS = {
    jan: 0, january: 0, feb: 1, february: 1, mar: 2, march: 2, apr: 3, april: 3,
    may: 4, jun: 5, june: 5, jul: 6, july: 6, aug: 7, august: 7,
    sep: 8, sept: 8, september: 8, oct: 9, october: 9, nov: 10, november: 10, dec: 11, december: 11,
  };

  function getZonedDateParts(timestampMs, timeZone) {
    const dt = new Date(timestampMs);
    const fmt = new Intl.DateTimeFormat("en-US", {
      timeZone: timeZone || undefined,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      weekday: "short",
    });
    const parts = Object.fromEntries(fmt.formatToParts(dt).map((p) => [p.type, p.value]));
    return {
      year: Number(parts.year),
      month: Number(parts.month), // 1..12
      day: Number(parts.day),     // 1..31
      dow: WEEKDAYS[parts.weekday.toLowerCase().slice(0, 3)],
    };
  }

  function makeUtcDate(year, month1Based, day) {
    return new Date(Date.UTC(year, month1Based - 1, day));
  }

  function toIsoDateUtc(d) {
    const yyyy = d.getUTCFullYear();
    const mm = String(d.getUTCMonth() + 1).padStart(2, "0");
    const dd = String(d.getUTCDate()).padStart(2, "0");
    return `${yyyy}-${mm}-${dd}`;
  }

  function addUtcDays(d, days) {
    return new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() + days));
  }

  function resolveMonthDay(baseUtc, month0Based, day) {
    const cand = new Date(Date.UTC(baseUtc.getUTCFullYear(), month0Based, day));
    if (cand.getUTCMonth() !== month0Based || cand.getUTCDate() !== day) return null;
    if (cand < addUtcDays(baseUtc, -7)) {
      return new Date(Date.UTC(baseUtc.getUTCFullYear() + 1, month0Based, day));
    }
    return cand;
  }

  function extractDateIso(normalized, timestampMs, timeZone, preferFutureOnSameDay) {
    const zoned = getZonedDateParts(timestampMs, timeZone);
    const baseUtc = makeUtcDate(zoned.year, zoned.month, zoned.day);

    const isoMatch = normalized.match(/\b(20\d{2}-\d{2}-\d{2})\b/);
    if (isoMatch) return isoMatch[1];

    const numericMatch = normalized.match(/\b(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?\b/);
    if (numericMatch) {
      const day = Number(numericMatch[1]);
      const month = Number(numericMatch[2]);
      const yearRaw = numericMatch[3] ? Number(numericMatch[3]) : null;
      if (month >= 1 && month <= 12 && day >= 1 && day <= 31) {
        const year = yearRaw == null ? zoned.year : yearRaw < 100 ? 2000 + yearRaw : yearRaw;
        const cand = new Date(Date.UTC(year, month - 1, day));
        if (cand.getUTCMonth() === month - 1 && cand.getUTCDate() === day) {
          if (yearRaw == null && cand < addUtcDays(baseUtc, -1)) {
            cand.setUTCFullYear(cand.getUTCFullYear() + 1);
          }
          return toIsoDateUtc(cand);
        }
      }
    }

    const dayMonth = normalized.match(
      /\b(\d{1,2})(?:st|nd|rd|th)?\s+(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)\b/i
    );
    if (dayMonth) {
      const resolved = resolveMonthDay(baseUtc, MONTHS[dayMonth[2].toLowerCase()], Number(dayMonth[1]));
      if (resolved) return toIsoDateUtc(resolved);
    }

    const monthDay = normalized.match(
      /\b(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)\s+(\d{1,2})(?:st|nd|rd|th)?\b/i
    );
    if (monthDay) {
      const resolved = resolveMonthDay(baseUtc, MONTHS[monthDay[1].toLowerCase()], Number(monthDay[2]));
      if (resolved) return toIsoDateUtc(resolved);
    }

    if (/\b(day after tomorrow|naalanniku|nalanniku|naalaikku apparam)\b/i.test(normalized)) {
      return toIsoDateUtc(addUtcDays(baseUtc, 2));
    }
    if (/\b(tomorrow|tmrw|tmw|naalaiku|nalaiku|naalaikku)\b/i.test(normalized)) {
      return toIsoDateUtc(addUtcDays(baseUtc, 1));
    }
    if (/\b(today|tonight|tdy|innaiku|inniku|iniku)\b/i.test(normalized)) {
      return toIsoDateUtc(baseUtc);
    }

    const weekdayRegex = /\b(next\s+)?(monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thu|friday|fri|saturday|sat|sunday|sun)\b/gi;
    const matches = [...normalized.matchAll(weekdayRegex)];
    if (matches.length > 0) {
      const chosen = preferFutureOnSameDay ? matches[matches.length - 1] : matches[0];
      const isNext = Boolean(chosen[1]);
      const targetDow = WEEKDAYS[chosen[2].toLowerCase()];
      let delta = (targetDow - zoned.dow + 7) % 7;
      if (isNext && delta === 0) delta = 7;
      else if (preferFutureOnSameDay && delta === 0) delta = 7;
      return toIsoDateUtc(addUtcDays(baseUtc, delta));
    }
    return null;
  }

  function extractTime24(normalized, preferUpdatedTarget) {
    const regex = /\b([01]?\d|2[0-3])(?:[:.](\d{2})\s*(am|pm)|:(\d{2})|\s*(am|pm)|\s+(mani|maniku))\b/gi;
    const found = [];
    for (const m of normalized.matchAll(regex)) {
      const hourRaw = Number(m[1]);
      const minRaw = Number(m[2] || m[4] || 0);
      const meridiem = (m[3] || m[5] || "").toLowerCase();
      const tamilMani = (m[6] || "").toLowerCase();
      if (minRaw > 59) continue;
      let hour24 = hourRaw;
      if (meridiem.startsWith("a")) hour24 = hourRaw === 12 ? 0 : hourRaw;
      else if (meridiem.startsWith("p")) hour24 = hourRaw === 12 ? 12 : hourRaw + 12;
      else if (tamilMani) hour24 = hourRaw >= 1 && hourRaw <= 7 ? hourRaw + 12 : hourRaw;
      if (hour24 >= 0 && hour24 <= 23) {
        found.push({
          idx: m.index || 0,
          val: `${String(hour24).padStart(2, "0")}:${String(minRaw).padStart(2, "0")}`,
        });
      }
    }
    const noonMatch = normalized.match(/\b(noon|12 noon)\b/i);
    if (noonMatch) {
      found.push({ idx: noonMatch.index || 0, val: "12:00" });
    }
    if (found.length === 0) return null;
    found.sort((a, b) => a.idx - b.idx);
    return preferUpdatedTarget ? found[found.length - 1].val : found[0].val;
  }

  function cleanVenue(text) {
    const trimmed = text
      .trim()
      .replace(/[.,;!?]+$/, "")
      .replace(/\s+(at|on|by|from|for|to)\s+.*$/i, "")
      .trim();
    if (trimmed.length < 2) return null;
    if (WEEKDAYS[trimmed.toLowerCase()] !== undefined) return null;
    return trimmed;
  }

  function extractVenue(raw, preferUpdatedTarget) {
    if (preferUpdatedTarget) {
      const updatedMatches = [
        ...raw.matchAll(
          /(?:venue|location|room|hall|place)\s+(?:changed|moved|shifted|updated)?\s*to\s+([A-Za-z0-9][A-Za-z0-9\s-]{1,35})|(?:moved|shifted)\s+(?:from\s+[A-Za-z0-9\s-]+?\s+)?to\s+((?:room|hall|lab|block|lh|auditorium|seminar hall|conference room|zoom|google meet|meet|teams)[A-Za-z0-9\s-]{0,25})/gi
        ),
      ];
      if (updatedMatches.length > 0) {
        const last = updatedMatches[updatedMatches.length - 1];
        const cleaned = cleanVenue(last[1] || last[2] || "");
        if (cleaned) return cleaned;
      }
    }
    const venueMatches = [
      ...raw.matchAll(
        /(?:\b(?:in|at)\s+)?\b((?:room|rm|hall|lab|block|lh|seminar hall|conference room|auditorium|office|library|cafeteria)\s*[-#]?\s*[A-Za-z0-9]{0,12}(?:\s+[A-Za-z0-9]{1,10})?)/gi
      ),
    ];
    if (venueMatches.length > 0) {
      const chosen = preferUpdatedTarget ? venueMatches[venueMatches.length - 1] : venueMatches[0];
      const cleaned = cleanVenue(chosen[1]);
      if (cleaned) return cleaned;
    }
    const platformMatches = [...raw.matchAll(/\b(google meet|zoom|ms teams|microsoft teams|teams|online)\b/gi)];
    if (platformMatches.length > 0) {
      const chosen = preferUpdatedTarget ? platformMatches[platformMatches.length - 1] : platformMatches[0];
      return chosen[1].charAt(0).toUpperCase() + chosen[1].slice(1);
    }
    return null;
  }

  function toReadableTitle(text) {
    return text
      .split(/\s+/)
      .filter(Boolean)
      .map((w) => (w === w.toUpperCase() && w.length <= 5 ? w : w[0].toUpperCase() + w.slice(1)))
      .join(" ");
  }

  function extractTitle(raw, existingTitles) {
    const lower = raw.toLowerCase();
    const sorted = [...existingTitles].sort((a, b) => b.length - a.length);
    for (const candidate of sorted) {
      const c = candidate.trim().toLowerCase();
      if (c.length >= 3 && new RegExp(`\\b${c.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}\\b`, "i").test(lower)) {
        return candidate;
      }
    }
    let working = raw
      .replace(/^\s*(hey|hi|hello|guys|team|all|fyi|update|note|reminder)[:!,\s-]+/i, "")
      .trim();
    const cut = working.search(
      /\s+(?:is\s+|are\s+|has been\s+|got\s+)?(?:on|at|in|from|for|back on|scheduled|shifted|postponed|preponed|rescheduled|reinstated|moved|extended|pushed|delayed|updated|changed|cancel+ed|canceled|called off)\b|\s+->\s+/i
    );
    if (cut >= 2) working = working.slice(0, cut);
    working = working
      .replace(
        /\b(today|tomorrow|tmrw|naalaiku|nalaiku|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)\b.*$/i,
        ""
      )
      .replace(/\b(ku|la|oda|nu)\b\s*$/i, "")
      .replace(/\b(is|are|was|has been|got|will be|aayiduchu|aachu)\b\s*$/i, "")
      .replace(/^[\s:,\-.!?]+|[\s:,\-.!?]+$/g, "");

    if (working.length >= 2 && working.length <= 60 && !GENERIC_PRONOUNS.has(working.toLowerCase())) {
      return toReadableTitle(working);
    }
    const kwMatch = raw.match(
      /(?:\b[A-Za-z0-9&-]+\s+){0,2}\b(review|meeting|sync|standup|demo|viva|exam|test|quiz|submission|deadline|class|lecture|lab|workshop|seminar|interview|call|session|presentation|practice|rehearsal|match|dinner|lunch|appointment|hackathon|pitch|sprint|retro|panel|briefing|orientation|training)\b/i
    );
    if (kwMatch) {
      return toReadableTitle(kwMatch[0].trim());
    }
    return null;
  }

  function isPureChatter(normalized) {
    if (EXACT_CHATTER.has(normalized.replace(/[.!? ]+$/g, ""))) return true;
    const hasCue =
      CANCEL_PATTERNS.some((p) => p.test(normalized)) ||
      CHANGE_PATTERNS.some((p) => p.test(normalized)) ||
      EVENT_KEYWORDS.some((p) => p.test(normalized)) ||
      /\b([01]?\d|2[0-3])(?:[:.]\d{2}\s*(am|pm)|:\d{2}|\s*(am|pm)|\s+(mani|maniku))\b/i.test(normalized) ||
      /\b(today|tonight|tomorrow|tmrw|naalaiku|nalaiku|innaiku|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)\b/i.test(
        normalized
      );
    return !hasCue;
  }

  function extractEvent(message, existingTitles = [], timeZone = null) {
    const trimmed = (message.text || "").trim();
    if (!trimmed) return { isPlanRelated: false, action: "NONE", confidence: 0, reason: "Empty message" };
    if (!/[\p{L}\p{N}]/u.test(trimmed)) {
      return { isPlanRelated: false, action: "NONE", confidence: 0, reason: "Emoji or punctuation only" };
    }

    const raw = trimmed.replace(EDITED_SUFFIX_PATTERN, "").trim().slice(0, 1000);
    const normalized = raw.toLowerCase().replace(/\s+/g, " ");
    if (DELETED_MESSAGE_PATTERNS.some((p) => p.test(normalized))) {
      return { isPlanRelated: false, action: "NONE", confidence: 0, reason: "Deleted message notification" };
    }
    if (isPureChatter(normalized)) {
      return { isPlanRelated: false, action: "NONE", confidence: 0, reason: "Casual chatter" };
    }

    const hasCancel = CANCEL_PATTERNS.some((p) => p.test(normalized));
    const hasChange = CHANGE_PATTERNS.some((p) => p.test(normalized));
    const hasUncertainty = UNCERTAINTY_PATTERNS.some((p) => p.test(normalized));
    const hasVague = VAGUE_TIME_PATTERNS.some((p) => p.test(normalized));
    const hasKeyword = EVENT_KEYWORDS.some((p) => p.test(normalized));

    const dateIso = extractDateIso(normalized, message.timestampMs, timeZone, hasChange);
    const time24 = extractTime24(normalized, hasChange);
    const venue = extractVenue(raw, hasChange);
    const hasDetails = Boolean(dateIso || time24 || venue);

    let action = "NONE";
    if (hasCancel && (hasKeyword || existingTitles.length > 0 || hasDetails)) action = "CANCELLED";
    else if (hasChange && (hasDetails || hasKeyword || existingTitles.length > 0)) action = "CHANGED";
    else if (hasKeyword && hasDetails) action = "NEW";
    else if (
      hasKeyword &&
      (/\b(scheduled|confirmed|booked|starts|starting|begins|on|at|in)\b/i.test(normalized) ||
        /\b(tomorrow|today|naalaiku)\b/i.test(normalized))
    ) {
      action = "NEW";
    } else if (dateIso && time24) {
      action = "NEW";
    }

    if (action === "NONE") {
      return { isPlanRelated: false, action: "NONE", confidence: 0, reason: "No schedule or plan-change cues" };
    }

    const isQuestionOnly = raw.trimEnd().endsWith("?") && !hasChange && !hasCancel && QUESTION_START_PATTERN.test(normalized);
    if (isQuestionOnly) {
      return {
        isPlanRelated: true,
        action: "NEW",
        title: extractTitle(raw, existingTitles),
        dateIso,
        time24,
        venue,
        confidence: 0.42,
        reason: "Message is phrased as a question; needs confirmation",
      };
    }

    const title = extractTitle(raw, existingTitles);
    const hasMultipleTimes = /\b\d{1,2}(?:[:.]\d{2})?\s*(?:am|pm)?\s*(?:or|\/)\s*\d{1,2}(?:[:.]\d{2})?\s*(?:am|pm)\b/i.test(
      normalized
    );

    const zoned = getZonedDateParts(message.timestampMs, timeZone);
    const todayIso = toIsoDateUtc(makeUtcDate(zoned.year, zoned.month, zoned.day));
    const isPastDate = Boolean(dateIso && dateIso < todayIso);

    let score = 0.5;
    if (title) score += 0.18;
    if (hasKeyword) score += 0.12;
    if (dateIso) score += 0.12;
    if (time24) score += 0.12;
    if (venue) score += 0.08;
    if (action === "CANCELLED") score += 0.15;
    if (action === "CHANGED" && hasDetails) score += 0.1;

    if (hasUncertainty) score -= 0.4;
    if (hasVague && !hasDetails) score -= 0.35;
    if (hasMultipleTimes) score -= 0.45;
    if (isPastDate) score -= 0.35;
    if (action === "CHANGED" && !hasDetails) score -= 0.25;
    if (raw.trimEnd().endsWith("?")) score -= 0.25;
    if (!title) score -= 0.15;

    const maxCap = hasUncertainty || hasMultipleTimes || isPastDate ? 0.55 : 0.98;
    const confidence = Math.max(0.05, Math.min(maxCap, score));

    return {
      isPlanRelated: true,
      action,
      title,
      dateIso,
      time24,
      venue,
      confidence,
      reason: `Rule-based ${action.toLowerCase()}${hasUncertainty ? " (tentative)" : ""}${isPastDate ? " (past date)" : ""}`,
    };
  }

  // --- Pipeline & Reconciliation ---
  function normalizeTitle(t) {
    return (t || "").toLowerCase().replace(/[^a-z0-9\s]/g, " ").replace(/\s+/g, " ").trim();
  }

  function titleSimilarity(a, b) {
    if (!a || !b) return 0;
    if (a === b) return 1;
    if (a.includes(b) || b.includes(a)) return 0.85;
    const stop = new Set(["the", "for", "and", "with", "our", "your", "this", "that"]);
    const tokA = new Set(a.split(/\s+/).filter((w) => w.length >= 2 && !stop.has(w)));
    const tokB = new Set(b.split(/\s+/).filter((w) => w.length >= 2 && !stop.has(w)));
    if (tokA.size === 0 || tokB.size === 0) return 0;
    let inter = 0;
    for (const x of tokA) if (tokB.has(x)) inter += 1;
    return inter / (tokA.size + tokB.size - inter);
  }

  function formatDateLabel(dateIso) {
    if (!dateIso) return "Unscheduled";
    const [y, m, d] = dateIso.split("-").map(Number);
    const dt = new Date(y, m - 1, d);
    return new Intl.DateTimeFormat("en-US", { weekday: "short", day: "numeric", month: "short" }).format(dt);
  }

  function formatTimeLabel(time24) {
    if (!time24) return "Time TBD";
    const [h, m] = time24.split(":").map(Number);
    const suffix = h >= 12 ? "PM" : "AM";
    const h12 = h % 12 === 0 ? 12 : h % 12;
    return `${h12}:${String(m).padStart(2, "0")} ${suffix}`;
  }

  function formatSchedule(dateIso, time24, venue) {
    const parts = [];
    if (dateIso) parts.push(formatDateLabel(dateIso));
    if (time24) parts.push(formatTimeLabel(time24));
    if (venue) parts.push(venue);
    return parts.length ? parts.join(" • ") : "TBD";
  }

  function formatTimestamp(ms) {
    return new Intl.DateTimeFormat("en-US", {
      day: "numeric",
      month: "short",
      hour: "numeric",
      minute: "2-digit",
    }).format(new Date(ms));
  }

  function createDefaultState() {
    return {
      version: STATE_VERSION,
      activeView: "today",
      filter: "ALL",
      strictChatFilter: false,
      enabledApps: new Set(DEFAULT_ENABLED_APPS),
      allowedChats: [...DEFAULT_ALLOWED_CHATS],
      commitments: [],
      changes: [],
      reviews: [],
      processedFingerprints: new Set(),
      log: [],
      nextId: 1,
    };
  }

  function loadPersistedState() {
    const fallback = createDefaultState();
    try {
      const raw = window.localStorage.getItem(STORAGE_KEY);
      if (!raw) return fallback;
      const parsed = JSON.parse(raw);
      if (!parsed || parsed.version !== STATE_VERSION || !Array.isArray(parsed.commitments)) {
        return fallback;
      }
      return {
        version: STATE_VERSION,
        activeView: ["today", "review", "setup"].includes(parsed.activeView) ? parsed.activeView : "today",
        filter: ["ALL", "CHANGED", "ACTIVE", "CANCELLED"].includes(parsed.filter) ? parsed.filter : "ALL",
        strictChatFilter: Boolean(parsed.strictChatFilter),
        enabledApps: new Set(Array.isArray(parsed.enabledApps) ? parsed.enabledApps : DEFAULT_ENABLED_APPS),
        allowedChats: Array.isArray(parsed.allowedChats) ? parsed.allowedChats : [...DEFAULT_ALLOWED_CHATS],
        commitments: parsed.commitments,
        changes: Array.isArray(parsed.changes) ? parsed.changes : [],
        reviews: Array.isArray(parsed.reviews) ? parsed.reviews : [],
        processedFingerprints: new Set(
          Array.isArray(parsed.processedFingerprints) ? parsed.processedFingerprints : []
        ),
        log: Array.isArray(parsed.log) ? parsed.log : [],
        nextId: typeof parsed.nextId === "number" && parsed.nextId > 0 ? parsed.nextId : 1,
      };
    } catch (_e) {
      return fallback;
    }
  }

  function savePersistedState(st) {
    try {
      const serializable = {
        version: STATE_VERSION,
        activeView: st.activeView,
        filter: st.filter,
        strictChatFilter: st.strictChatFilter,
        enabledApps: [...st.enabledApps],
        allowedChats: st.allowedChats,
        commitments: st.commitments,
        changes: st.changes,
        reviews: st.reviews,
        processedFingerprints: [...st.processedFingerprints],
        log: st.log.slice(0, 50),
        nextId: st.nextId,
      };
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(serializable));
    } catch (_e) {
      // Gracefully ignore when storage is unavailable or full (e.g. private mode).
    }
  }

  function rankCandidates(extractedTitle, list) {
    const norm = normalizeTitle(extractedTitle);
    return list
      .map((c) => ({ commitment: c, score: norm ? titleSimilarity(norm, c.normalizedTitle) : 0 }))
      .sort((a, b) => b.score - a.score);
  }

  function pickSingleMatch(extractedTitle, activeInChat, ranked) {
    if (activeInChat.length === 0) return { type: "NONE" };
    if (!extractedTitle) {
      return activeInChat.length === 1
        ? { type: "MATCHED", commitment: activeInChat[0] }
        : { type: "AMBIGUOUS", candidates: activeInChat.slice(0, 3) };
    }
    const top = ranked[0];
    const second = ranked[1];
    if (top.score >= 0.45) {
      if (second && top.score - second.score < 0.15 && second.score >= 0.4) {
        return { type: "AMBIGUOUS", candidates: [top.commitment, second.commitment] };
      }
      return { type: "MATCHED", commitment: top.commitment };
    }
    if (activeInChat.length === 1) {
      return { type: "AMBIGUOUS", candidates: [activeInChat[0]] };
    }
    return { type: "AMBIGUOUS", candidates: ranked.slice(0, 2).map((r) => r.commitment) };
  }

  function applyUpdateOnState(st, target, extraction, message) {
    const diffs = [];
    let inserted = 0;

    if (extraction.dateIso && extraction.dateIso !== target.dateIso) {
      const oldRaw = target.dateIso || null;
      const oldVal = formatDateLabel(target.dateIso);
      const newVal = formatDateLabel(extraction.dateIso);
      diffs.push(`${oldVal} → ${newVal}`);
      st.changes.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "CHANGED",
        fieldChanged: "DATE",
        oldValue: oldVal,
        newValue: newVal,
        rawOldValue: oldRaw,
        rawNewValue: extraction.dateIso,
        sourceMessage: message.text,
        sender: message.sender,
        messageTimestamp: message.timestampMs,
      });
      target.dateIso = extraction.dateIso;
      inserted++;
    }
    if (extraction.time24 && extraction.time24 !== target.time24) {
      const oldRaw = target.time24 || null;
      const oldVal = formatTimeLabel(target.time24);
      const newVal = formatTimeLabel(extraction.time24);
      diffs.push(`${oldVal} → ${newVal}`);
      st.changes.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "CHANGED",
        fieldChanged: "TIME",
        oldValue: oldVal,
        newValue: newVal,
        rawOldValue: oldRaw,
        rawNewValue: extraction.time24,
        sourceMessage: message.text,
        sender: message.sender,
        messageTimestamp: message.timestampMs,
      });
      target.time24 = extraction.time24;
      inserted++;
    }
    if (extraction.venue && (!target.venue || extraction.venue.toLowerCase() !== target.venue.toLowerCase())) {
      const oldRaw = target.venue || null;
      const oldVal = target.venue || "Unset";
      const newVal = extraction.venue;
      diffs.push(`${oldVal} → ${newVal}`);
      st.changes.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "CHANGED",
        fieldChanged: "VENUE",
        oldValue: oldVal,
        newValue: newVal,
        rawOldValue: oldRaw,
        rawNewValue: extraction.venue,
        sourceMessage: message.text,
        sender: message.sender,
        messageTimestamp: message.timestampMs,
      });
      target.venue = extraction.venue;
      inserted++;
    }
    if (inserted === 0) {
      const oldRawStatus = target.status;
      const oldVal = target.status === "CANCELLED"
        ? "Cancelled"
        : formatSchedule(target.dateIso, target.time24, target.venue);
      const newVal = formatSchedule(target.dateIso, target.time24, target.venue);
      diffs.push(`${oldVal} → ${newVal}`);
      st.changes.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "CHANGED",
        fieldChanged: target.status === "CANCELLED" ? "STATUS" : "SCHEDULE",
        oldValue: oldVal,
        newValue: newVal,
        rawOldValue: target.status === "CANCELLED" ? oldRawStatus : null,
        rawNewValue: "CHANGED",
        sourceMessage: message.text,
        sender: message.sender,
        messageTimestamp: message.timestampMs,
      });
    }

    const summary = diffs.join(" • ");
    target.status = "CHANGED";
    target.changeCount += 1;
    target.lastChangedSummary = summary;
    target.updatedAt = message.timestampMs;
    return summary;
  }

  function queueReviewOnState(st, message, chatKey, candidate, extraction, reason) {
    const id = st.nextId++;
    st.reviews.unshift({
      id,
      candidateId: candidate?.id || null,
      candidateTitle: candidate?.title || null,
      suggestedTitle: extraction.title || candidate?.title || "Plan Update",
      proposedAction: extraction.action,
      proposedDateIso: extraction.dateIso,
      proposedTime24: extraction.time24,
      proposedVenue: extraction.venue,
      chatKey,
      chatLabel: message.chatTitle.trim(),
      appPackage: message.appPackage,
      sender: message.sender,
      sourceMessage: message.text,
      messageTimestamp: message.timestampMs,
      reason,
      resolved: false,
    });
    return id;
  }

  function processIncomingMessageOnState(st, message, opts = {}) {
    if (!opts.bypassAppFilter && !st.enabledApps.has(message.appPackage)) {
      return { kind: "IGNORED", label: "Ignored: App not monitored" };
    }
    if (
      !opts.bypassAppFilter &&
      st.strictChatFilter &&
      !st.allowedChats.some((c) => c.toLowerCase() === message.chatTitle.trim().toLowerCase())
    ) {
      return { kind: "IGNORED", label: "Ignored: Chat not in allowlist" };
    }

    const chatKey = `${message.appPackage}|${message.chatTitle.trim().toLowerCase()}`;
    if (!opts.bypassDeduplication) {
      const bucket = Math.floor(message.timestampMs / 120000);
      const fp = `${chatKey}|${message.sender.trim().toLowerCase()}|${message.text
        .trim()
        .toLowerCase()
        .replace(/\s+/g, " ")}|${bucket}`;
      if (st.processedFingerprints.has(fp)) {
        return { kind: "DUPLICATE", label: "Duplicate skipped" };
      }
      st.processedFingerprints.add(fp);
    }

    const inChat = st.commitments.filter((c) => c.chatKey === chatKey);
    const activeInChat = inChat.filter((c) => c.status !== "CANCELLED");
    const cancelledInChat = inChat.filter((c) => c.status === "CANCELLED");
    const existingTitles = [...new Set(inChat.map((c) => c.title))];
    const extraction = extractEvent(message, existingTitles, opts.timeZone || null);

    if (!extraction.isPlanRelated || extraction.action === "NONE") {
      return { kind: "IGNORED", label: `Ignored: ${extraction.reason}` };
    }

    const ranked = rankCandidates(extraction.title, activeInChat);

    if (extraction.action === "NEW") {
      const top = ranked[0];
      if (top && top.score >= 0.7) {
        const existing = top.commitment;
        const sameDate = !extraction.dateIso || extraction.dateIso === existing.dateIso;
        const sameTime = !extraction.time24 || extraction.time24 === existing.time24;
        const sameVenue =
          !extraction.venue || (existing.venue && extraction.venue.toLowerCase() === existing.venue.toLowerCase());
        if (sameDate && sameTime && sameVenue) {
          return { kind: "IGNORED", label: `Ignored: Already tracked (${existing.title})` };
        }
        const reviewId = queueReviewOnState(
          st,
          message,
          chatKey,
          existing,
          extraction,
          `Conflicting schedule details for "${existing.title}"`
        );
        return { kind: "REVIEW", reviewId, label: `Needs review: Conflict for ${existing.title}` };
      }
      if (extraction.confidence < 0.65 || (!extraction.dateIso && !extraction.time24 && !extraction.venue)) {
        const reviewId = queueReviewOnState(
          st,
          message,
          chatKey,
          top?.score >= 0.35 ? top.commitment : null,
          extraction,
          `Uncertain new plan (${extraction.reason})`
        );
        return { kind: "REVIEW", reviewId, label: "Needs review: Uncertain plan" };
      }

      const id = st.nextId++;
      const title = extraction.title || "Upcoming Plan";
      const commitment = {
        id,
        title,
        normalizedTitle: normalizeTitle(title),
        dateIso: extraction.dateIso,
        time24: extraction.time24,
        venue: extraction.venue,
        chatKey,
        chatLabel: message.chatTitle.trim(),
        appPackage: message.appPackage,
        status: "ACTIVE",
        changeCount: 0,
        lastChangedSummary: null,
        updatedAt: message.timestampMs,
      };
      st.commitments.push(commitment);
      st.changes.push({
        id: st.nextId++,
        commitmentId: id,
        action: "NEW",
        fieldChanged: "CREATED",
        oldValue: null,
        newValue: formatSchedule(commitment.dateIso, commitment.time24, commitment.venue),
        sourceMessage: message.text,
        sender: message.sender,
        messageTimestamp: message.timestampMs,
      });
      return { kind: "CREATED", commitmentId: id, label: `Created: ${title}` };
    }

    let resolution = pickSingleMatch(extraction.title, activeInChat, ranked);

    if (extraction.action === "CANCELLED") {
      if (resolution.type === "NONE" && cancelledInChat.length > 0) {
        const alreadyCancelled = rankCandidates(extraction.title, cancelledInChat).find((r) => r.score >= 0.7);
        if (alreadyCancelled) {
          return { kind: "IGNORED", label: `Ignored: Already cancelled (${alreadyCancelled.commitment.title})` };
        }
      }
      if (resolution.type !== "MATCHED") {
        const cand = resolution.type === "AMBIGUOUS" ? resolution.candidates[0] : null;
        const reason =
          resolution.type === "AMBIGUOUS"
            ? `Cancellation could refer to multiple plans in ${message.chatTitle}`
            : `Cancellation detected, but no matching commitment found in ${message.chatTitle}`;
        const reviewId = queueReviewOnState(st, message, chatKey, cand, extraction, reason);
        return { kind: "REVIEW", reviewId, label: `Needs review: ${reason}` };
      }
      const matched = resolution.commitment;
      if (extraction.confidence < 0.65) {
        const reviewId = queueReviewOnState(
          st,
          message,
          chatKey,
          matched,
          extraction,
          `Uncertain cancellation for "${matched.title}"`
        );
        return { kind: "REVIEW", reviewId, label: "Needs review: Uncertain cancellation" };
      }
      const oldSchedule = formatSchedule(matched.dateIso, matched.time24, matched.venue);
      const summary = `${oldSchedule} → Cancelled`;
      const prevStatus = matched.status;
      matched.status = "CANCELLED";
      matched.changeCount += 1;
      matched.lastChangedSummary = summary;
      matched.updatedAt = message.timestampMs;
      st.changes.push({
        id: st.nextId++,
        commitmentId: matched.id,
        action: "CANCELLED",
        fieldChanged: "STATUS",
        oldValue: oldSchedule,
        newValue: "Cancelled",
        rawOldValue: prevStatus,
        rawNewValue: "CANCELLED",
        sourceMessage: message.text,
        sender: message.sender,
        messageTimestamp: message.timestampMs,
      });
      return { kind: "UPDATED", commitmentId: matched.id, label: `Updated: ${summary}` };
    }

    // CHANGED
    if (resolution.type === "NONE" && cancelledInChat.length > 0) {
      const cancelledMatch = rankCandidates(extraction.title, cancelledInChat).find((r) => r.score >= 0.7);
      if (cancelledMatch) resolution = { type: "MATCHED", commitment: cancelledMatch.commitment };
    }
    if (resolution.type !== "MATCHED") {
      const cand = resolution.type === "AMBIGUOUS" ? resolution.candidates[0] : null;
      const reason =
        resolution.type === "AMBIGUOUS"
          ? `Unclear which plan in ${message.chatTitle} changed (${resolution.candidates.map((c) => c.title).join(", ")})`
          : `Change detected, but no active commitment matched in ${message.chatTitle}`;
      const reviewId = queueReviewOnState(st, message, chatKey, cand, extraction, reason);
      return { kind: "REVIEW", reviewId, label: `Needs review: ${reason}` };
    }

    const target = resolution.commitment;
    const hasConcreteUpdate =
      target.status === "CANCELLED" ||
      (extraction.dateIso && extraction.dateIso !== target.dateIso) ||
      (extraction.time24 && extraction.time24 !== target.time24) ||
      (extraction.venue && (!target.venue || extraction.venue.toLowerCase() !== target.venue.toLowerCase()));

    if (extraction.confidence < 0.65 || !hasConcreteUpdate) {
      const reviewId = queueReviewOnState(
        st,
        message,
        chatKey,
        target,
        extraction,
        `Update needs confirmation for "${target.title}"`
      );
      return { kind: "REVIEW", reviewId, label: `Needs review: Low confidence for ${target.title}` };
    }

    const summary = applyUpdateOnState(st, target, extraction, message);
    return { kind: "UPDATED", commitmentId: target.id, label: `Updated: ${summary}` };
  }

  function createManualCommitmentOnState(st, opts) {
    const nowMs = opts.nowMs || Date.now();
    const cleanTitle = (opts.title || "").trim() || "New Plan";
    const cleanDate = (opts.dateIso || "").trim() || null;
    const cleanTime = (opts.time24 || "").trim() || null;
    const cleanVenue = (opts.venue || "").trim() || null;
    const cleanChat = (opts.chatLabel || "").trim() || "Personal";
    const appPackage = opts.appPackage || "com.stillon.manual";
    const id = st.nextId++;
    const commitment = {
      id,
      title: cleanTitle,
      normalizedTitle: normalizeTitle(cleanTitle),
      dateIso: cleanDate,
      time24: cleanTime,
      venue: cleanVenue,
      chatKey: `${appPackage}|${cleanChat.toLowerCase()}`,
      chatLabel: cleanChat,
      appPackage,
      status: "ACTIVE",
      changeCount: 0,
      lastChangedSummary: null,
      updatedAt: nowMs,
    };
    st.commitments.push(commitment);
    st.changes.push({
      id: st.nextId++,
      commitmentId: id,
      action: "NEW",
      fieldChanged: "CREATED",
      oldValue: null,
      newValue: formatSchedule(cleanDate, cleanTime, cleanVenue),
      sourceMessage: "Added manually",
      sender: "You",
      messageTimestamp: nowMs,
    });
    return id;
  }

  function editCommitmentOnState(st, commitmentId, opts) {
    const target = st.commitments.find((c) => c.id === commitmentId);
    if (!target) return false;
    const nowMs = opts.nowMs || Date.now();
    const cleanTitle = (opts.title || "").trim() || target.title;
    const cleanDate = (opts.dateIso || "").trim() || null;
    const cleanTime = (opts.time24 || "").trim() || null;
    const cleanVenue = (opts.venue || "").trim() || null;

    const diffs = [];
    const entries = [];
    if (cleanTitle !== target.title) {
      diffs.push(`${target.title} → ${cleanTitle}`);
      entries.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "EDITED",
        fieldChanged: "TITLE",
        oldValue: target.title,
        newValue: cleanTitle,
        rawOldValue: target.title,
        rawNewValue: cleanTitle,
        sourceMessage: "Edited by user",
        sender: "You",
        messageTimestamp: nowMs,
      });
    }
    if (cleanDate !== (target.dateIso || null)) {
      const oldL = formatDateLabel(target.dateIso);
      const newL = formatDateLabel(cleanDate);
      diffs.push(`${oldL} → ${newL}`);
      entries.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "EDITED",
        fieldChanged: "DATE",
        oldValue: oldL,
        newValue: newL,
        rawOldValue: target.dateIso || null,
        rawNewValue: cleanDate,
        sourceMessage: "Edited by user",
        sender: "You",
        messageTimestamp: nowMs,
      });
    }
    if (cleanTime !== (target.time24 || null)) {
      const oldL = formatTimeLabel(target.time24);
      const newL = formatTimeLabel(cleanTime);
      diffs.push(`${oldL} → ${newL}`);
      entries.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "EDITED",
        fieldChanged: "TIME",
        oldValue: oldL,
        newValue: newL,
        rawOldValue: target.time24 || null,
        rawNewValue: cleanTime,
        sourceMessage: "Edited by user",
        sender: "You",
        messageTimestamp: nowMs,
      });
    }
    if (cleanVenue !== (target.venue || null)) {
      const oldL = target.venue || "Unset";
      const newL = cleanVenue || "Unset";
      diffs.push(`${oldL} → ${newL}`);
      entries.push({
        id: st.nextId++,
        commitmentId: target.id,
        action: "EDITED",
        fieldChanged: "VENUE",
        oldValue: oldL,
        newValue: newL,
        rawOldValue: target.venue || null,
        rawNewValue: cleanVenue,
        sourceMessage: "Edited by user",
        sender: "You",
        messageTimestamp: nowMs,
      });
    }
    if (entries.length === 0) return false;

    target.title = cleanTitle;
    target.normalizedTitle = normalizeTitle(cleanTitle);
    target.dateIso = cleanDate;
    target.time24 = cleanTime;
    target.venue = cleanVenue;
    target.status = "CHANGED";
    target.changeCount += 1;
    target.lastChangedSummary = diffs.join(" • ");
    target.updatedAt = nowMs;
    st.changes.push(...entries);
    return true;
  }

  function revertChangeOnState(st, commitmentId, changeId, nowMs = Date.now()) {
    const target = st.commitments.find((c) => c.id === commitmentId);
    const ch = st.changes.find((item) => item.id === changeId);
    if (!target || !ch || ch.commitmentId !== commitmentId) return false;
    if (ch.action === "NEW" || ch.action === "REVERTED") return false;

    if (ch.fieldChanged === "DATE") {
      target.dateIso = ch.rawOldValue ?? null;
    } else if (ch.fieldChanged === "TIME") {
      target.time24 = ch.rawOldValue ?? null;
    } else if (ch.fieldChanged === "VENUE") {
      target.venue = ch.rawOldValue ?? null;
    } else if (ch.fieldChanged === "TITLE") {
      const restoredTitle = ch.rawOldValue || ch.oldValue || target.title;
      target.title = restoredTitle;
      target.normalizedTitle = normalizeTitle(restoredTitle);
    } else if (ch.fieldChanged === "STATUS") {
      target.status = ch.rawOldValue === "CANCELLED" ? "CANCELLED" : "CHANGED";
    } else {
      return false;
    }

    target.status = target.status === "CANCELLED" ? "CANCELLED" : "CHANGED";
    target.changeCount += 1;
    target.lastChangedSummary = `Reverted ${ch.fieldChanged.toLowerCase()}: ${ch.newValue || ""} → ${ch.oldValue || ""}`;
    target.updatedAt = nowMs;
    st.changes.push({
      id: st.nextId++,
      commitmentId: target.id,
      action: "REVERTED",
      fieldChanged: ch.fieldChanged,
      oldValue: ch.newValue,
      newValue: ch.oldValue,
      rawOldValue: ch.rawNewValue ?? null,
      rawNewValue: ch.rawOldValue ?? null,
      sourceMessage: "Reverted by user",
      sender: "You",
      messageTimestamp: nowMs,
    });
    return true;
  }

  function buildTodaySummaryOnState(st, todayIso, nowMs = Date.now()) {
    const resolvedToday = todayIso || toIsoDateUtc(new Date(nowMs - new Date(nowMs).getTimezoneOffset() * 60000));
    const activeToday = st.commitments.filter((c) => c.dateIso === resolvedToday && c.status !== "CANCELLED");
    const openReviews = st.reviews.filter((r) => !r.resolved).length;
    const midnightMs = new Date(`${resolvedToday}T00:00:00`).getTime();
    const recentUpdates = st.changes.filter(
      (ch) => ch.action !== "NEW" && (!Number.isFinite(midnightMs) || ch.messageTimestamp >= midnightMs)
    );
    const updatedIds = new Set(recentUpdates.map((ch) => ch.commitmentId));
    const cancelledCount = recentUpdates.filter(
      (ch) => ch.action === "CANCELLED" || (ch.fieldChanged === "STATUS" && ch.newValue === "Cancelled")
    ).length;

    if (st.commitments.length === 0 && st.changes.length === 0 && openReviews === 0) {
      return {
        headline: "Nothing tracked yet.",
        details: "Incoming chat plans and schedule shifts will appear here automatically.",
      };
    }

    const parts = [];
    if (updatedIds.size > 0) parts.push(`${updatedIds.size} ${updatedIds.size === 1 ? "plan" : "plans"} updated today`);
    if (cancelledCount > 0) parts.push(`${cancelledCount} cancelled`);
    if (activeToday.length > 0) parts.push(`${activeToday.length} ${activeToday.length === 1 ? "event" : "events"} on today's schedule`);
    if (openReviews > 0) parts.push(`${openReviews} waiting in Needs Review`);

    const headline = parts.length > 0 ? `${parts.join(" • ")}.` : "No plan changes recorded today.";
    const byId = new Map(st.commitments.map((c) => [c.id, c]));
    const highlights = [];
    const seen = new Set();
    for (const ch of [...recentUpdates].reverse()) {
      if (seen.has(ch.commitmentId)) continue;
      const item = byId.get(ch.commitmentId);
      if (!item) continue;
      seen.add(ch.commitmentId);
      if (ch.action === "CANCELLED") highlights.push(`${item.title} cancelled`);
      else if (ch.action === "REVERTED") highlights.push(`${item.title} reverted (${ch.newValue || ""})`);
      else highlights.push(`${item.title} (${ch.oldValue || ""} → ${ch.newValue || ""})`);
      if (highlights.length >= 2) break;
    }
    if (highlights.length === 0 && activeToday.length > 0) {
      const next = activeToday[0];
      highlights.push(`Next today: ${next.title} (${formatSchedule(null, next.time24, next.venue)})`);
    }
    return { headline, details: highlights.join(" • ") };
  }

  function findUpcomingRemindersOnState(st, nowMs = Date.now(), windowMinutes = 120) {
    return st.commitments
      .filter((c) => c.status !== "CANCELLED" && c.dateIso)
      .map((c) => {
        const eventMs = new Date(`${c.dateIso}T${c.time24 || "09:00"}:00`).getTime();
        const diffMin = Math.round((eventMs - nowMs) / 60000);
        return { commitment: c, diffMin };
      })
      .filter((x) => Number.isFinite(x.diffMin) && x.diffMin >= 0 && x.diffMin <= windowMinutes)
      .sort((a, b) => a.diffMin - b.diffMin);
  }

  function exportBackupJson(st, exportedAtMs = Date.now()) {
    return JSON.stringify(
      {
        version: 1,
        exportedAt: exportedAtMs,
        commitments: st.commitments,
        changes: st.changes,
      },
      null,
      2
    );
  }

  function importBackupJsonOnState(st, rawJson) {
    const parsed = JSON.parse(rawJson);
    if (!parsed || parsed.version !== 1 || !Array.isArray(parsed.commitments) || !Array.isArray(parsed.changes)) {
      throw new Error("Invalid StillOn v1 backup file.");
    }
    st.commitments = parsed.commitments.map((c) => ({
      ...c,
      normalizedTitle: c.normalizedTitle || normalizeTitle(c.title || ""),
      status: ["ACTIVE", "CHANGED", "CANCELLED"].includes(c.status) ? c.status : "ACTIVE",
    }));
    st.changes = parsed.changes.map((ch) => ({ ...ch }));
    st.reviews = [];
    st.processedFingerprints.clear();
    let maxId = 0;
    for (const c of st.commitments) if (typeof c.id === "number" && c.id > maxId) maxId = c.id;
    for (const ch of st.changes) if (typeof ch.id === "number" && ch.id > maxId) maxId = ch.id;
    st.nextId = Math.max(st.nextId, maxId + 1);
    return st.commitments.length;
  }

  function inferChatLabelFromFilename(fileName) {
    if (!fileName) return null;
    const noExt = String(fileName).replace(/\.[^.]+$/, "").trim();
    const waPrefix = /^WhatsApp Chat with /i;
    const stripped = waPrefix.test(noExt) ? noExt.replace(waPrefix, "").trim() : /^_chat$/i.test(noExt) ? "" : noExt;
    return stripped || null;
  }

  function parseFlexibleDate(raw) {
    const parts = String(raw || "").trim().split(/[/-]/).map((n) => parseInt(n, 10));
    if (parts.length !== 3 || parts.some((n) => !Number.isFinite(n))) return null;
    let y, m, d;
    if (parts[0] >= 1000) {
      [y, m, d] = parts;
    } else {
      y = parts[2] < 100 ? 2000 + parts[2] : parts[2];
      if (parts[0] > 12) [d, m] = [parts[0], parts[1]];
      else if (parts[1] > 12) [m, d] = [parts[0], parts[1]];
      else [d, m] = [parts[0], parts[1]];
    }
    const dt = new Date(y, m - 1, d);
    if (dt.getFullYear() !== y || dt.getMonth() !== m - 1 || dt.getDate() !== d) return null;
    return { y, m, d };
  }

  function parseFlexibleTime(raw) {
    const cleaned = String(raw || "").replace(/[\u202F\u00A0]/g, " ").trim().toUpperCase();
    const amPm = cleaned.endsWith("AM") ? "AM" : cleaned.endsWith("PM") ? "PM" : null;
    const parts = cleaned.replace(/(?:AM|PM)$/, "").trim().split(":").map((n) => parseInt(n, 10));
    if (parts.length < 2 || parts.slice(0, 2).some((n) => !Number.isFinite(n))) return null;
    let h = parts[0];
    const min = parts[1];
    const sec = Number.isFinite(parts[2]) ? parts[2] : 0;
    if (amPm === "AM" && h === 12) h = 0;
    if (amPm === "PM" && h >= 1 && h <= 11) h += 12;
    if (h < 0 || h > 23 || min < 0 || min > 59) return null;
    return { h, min, sec };
  }

  function parseRealChatTranscript(rawText, opts = {}) {
    const defaultChat = (opts.chatTitle || "").trim() || "Imported Chat";
    const appPackage = opts.appPackage || "com.whatsapp";
    const fallbackTs = opts.fallbackTimestampMs || Date.now();
    const lines = String(rawText || "").replace(/\r\n/g, "\n").replace(/\r/g, "\n").split("\n");

    const iosRe = /^[\u200E\u200F]*\[(\d{1,4}[/-]\d{1,2}[/-]\d{2,4}),\s*(\d{1,2}:\d{2}(?::\d{2})?(?:[\s\u202F\u00A0]*(?:AM|PM))?)]\s*([^:]+?):\s*(.*)$/i;
    const andRe = /^[\u200E\u200F]*(\d{1,4}[/-]\d{1,2}[/-]\d{2,4}),\s*(\d{1,2}:\d{2}(?::\d{2})?(?:[\s\u202F\u00A0]*(?:AM|PM))?)\s*-\s*([^:]+?):\s*(.*)$/i;
    const sysRe = /^[\u200E\u200F]*(?:\[)?\d{1,4}[/-]\d{1,2}[/-]\d{2,4},\s*\d{1,2}:\d{2}.*?(?:]|-)\s*[^:]+$/;
    const ignoredBodies = [
      "messages and calls are end-to-end encrypted",
      "<media omitted>",
      "image omitted",
      "video omitted",
      "audio omitted",
      "sticker omitted",
      "document omitted",
      "this message was deleted",
      "you deleted this message",
    ];
    const isIgnored = (body) => {
      const lower = String(body || "").trim().toLowerCase();
      return !lower || ignoredBodies.some((p) => lower.includes(p));
    };

    const messages = [];
    let skippedSystem = 0;
    let seq = 0;
    let lastWasExport = false;

    for (const rawLine of lines) {
      const line = rawLine.replace(/[\u200E\u200F]/g, "").trimEnd();
      if (!line.trim()) continue;
      const m = iosRe.exec(line) || andRe.exec(line);
      if (m) {
        let [, dateStr, timeStr, senderRaw, body] = m;
        senderRaw = senderRaw.trim();
        body = body.trim();
        if (isIgnored(body)) {
          skippedSystem++;
          lastWasExport = false;
          continue;
        }
        let sender = senderRaw || defaultChat;
        let resolvedChat = defaultChat;
        // Support stilon-mac-messages.py "[YYYY-MM-DD, HH:MM:SS] Sender (Chat): body"
        const macTag = /^(.*)\(([^)]+)\)$/.exec(senderRaw);
        if (macTag && macTag[1].trim() && macTag[2].trim()) {
          sender = macTag[1].trim();
          resolvedChat = macTag[2].trim();
        }
        const dp = parseFlexibleDate(dateStr);
        const tp = parseFlexibleTime(timeStr) || { h: 9, min: 0, sec: 0 };
        const ts = dp
          ? new Date(dp.y, dp.m - 1, dp.d, tp.h, tp.min, tp.sec).getTime()
          : fallbackTs + seq++ * 1000;
        messages.push({ appPackage, chatTitle: resolvedChat, sender, text: body, timestampMs: ts });
        lastWasExport = true;
        continue;
      }

      if (sysRe.test(line)) {
        skippedSystem++;
        lastWasExport = false;
        continue;
      }

      const trimmed = line.trim();
      const colonIdx = trimmed.indexOf(":");
      const hasPlainSender =
        colonIdx >= 1 &&
        colonIdx <= 28 &&
        /[a-zA-Z]/.test(trimmed.slice(0, colonIdx)) &&
        trimmed.slice(colonIdx + 1).trim().length > 0;

      if (lastWasExport && messages.length > 0 && !hasPlainSender) {
        messages[messages.length - 1].text = `${messages[messages.length - 1].text}\n${trimmed}`.trim();
      } else {
        lastWasExport = false;
        const sender = hasPlainSender ? trimmed.slice(0, colonIdx).trim() : defaultChat;
        const body = hasPlainSender ? trimmed.slice(colonIdx + 1).trim() : trimmed;
        if (isIgnored(body)) {
          skippedSystem++;
          continue;
        }
        messages.push({
          appPackage,
          chatTitle: defaultChat,
          sender,
          text: body,
          timestampMs: fallbackTs + seq++ * 1000,
        });
      }
    }

    messages.sort((a, b) => a.timestampMs - b.timestampMs);
    return { messages, skippedSystemLines: skippedSystem };
  }

  function importRealChatOnState(st, rawText, opts = {}) {
    const batch = parseRealChatTranscript(rawText, opts);
    let created = 0;
    let updated = 0;
    let reviews = 0;
    let skipped = 0;
    for (const msg of batch.messages) {
      st.enabledApps.add(msg.appPackage);
      if (!st.allowedChats.some((c) => c.toLowerCase() === msg.chatTitle.toLowerCase())) {
        st.allowedChats.push(msg.chatTitle);
      }
      const out = processIncomingMessageOnState(st, msg, { bypassAppFilter: true });
      if (out.kind === "CREATED") created++;
      else if (out.kind === "UPDATED") updated++;
      else if (out.kind === "REVIEW") reviews++;
      else skipped++;
    }
    return { total: batch.messages.length, created, updated, reviews, skipped };
  }

  // Expose testable core API for tests.html
  window.StillOnCore = {
    extractEvent,
    createDefaultState,
    processIncomingMessageOnState,
    applyUpdateOnState,
    createManualCommitmentOnState,
    editCommitmentOnState,
    revertChangeOnState,
    buildTodaySummaryOnState,
    findUpcomingRemindersOnState,
    exportBackupJson,
    importBackupJsonOnState,
    inferChatLabelFromFilename,
    parseRealChatTranscript,
    importRealChatOnState,
    formatDateLabel,
    formatTimeLabel,
    formatSchedule,
  };

  // --- UI Controller (runs only on index.html where DOM elements exist) ---
  if (!document.getElementById("commitment-list")) {
    return;
  }

  const state = loadPersistedState();

  function logAndPersist(message, outcome) {
    state.log.unshift({ chatTitle: message.chatTitle, text: message.text, label: outcome.label });
    const statusEl = document.getElementById("pipeline-status");
    if (statusEl) statusEl.textContent = `${message.chatTitle}: ${outcome.label}`;
    savePersistedState(state);
  }

  function processMessage(message) {
    const outcome = processIncomingMessageOnState(state, message);
    logAndPersist(message, outcome);
  }

  function render() {
    renderNav();
    renderToday();
    renderReviews();
    renderSetup();
    renderLog();
    savePersistedState(state);
  }

  function renderNav() {
    const openReviews = state.reviews.filter((r) => !r.resolved);
    document.getElementById("nav-today-count").textContent = String(state.commitments.length);
    const revBadge = document.getElementById("nav-review-count");
    revBadge.hidden = openReviews.length === 0;
    revBadge.textContent = String(openReviews.length);

    for (const btn of document.querySelectorAll(".nav-btn")) {
      const active = btn.dataset.view === state.activeView;
      btn.classList.toggle("is-active", active);
      if (active) btn.setAttribute("aria-current", "page");
      else btn.removeAttribute("aria-current");
    }

    document.getElementById("view-today").hidden = state.activeView !== "today";
    document.getElementById("view-review").hidden = state.activeView !== "review";
    document.getElementById("view-setup").hidden = state.activeView !== "setup";
  }

  let currentDetailCommitmentId = null;
  let editingCommitmentId = null;

  function renderToday() {
    const changedCount = state.commitments.filter((c) => c.status === "CHANGED").length;
    document.getElementById("today-summary").textContent =
      state.commitments.length === 0
        ? "No commitments tracked yet. Inject a message or run a scenario."
        : `${state.commitments.length} tracked • ${changedCount} changed`;

    const reminders = findUpcomingRemindersOnState(state);
    const reminderBanner = document.getElementById("reminder-banner");
    reminderBanner.hidden = reminders.length === 0;
    if (!reminderBanner.hidden) {
      const next = reminders[0];
      document.getElementById("reminder-banner-title").textContent =
        `In-page reminder: ${next.commitment.title} in ${next.diffMin === 0 ? "under a minute" : `${next.diffMin} min`}`;
      document.getElementById("reminder-banner-sub").textContent =
        `${formatSchedule(next.commitment.dateIso, next.commitment.time24, next.commitment.venue)} • ${next.commitment.chatLabel}`;
    }

    const todaySummaryObj = buildTodaySummaryOnState(state);
    document.getElementById("what-changed-headline").textContent = todaySummaryObj.headline;
    const summaryDetailsEl = document.getElementById("what-changed-details");
    summaryDetailsEl.hidden = !todaySummaryObj.details;
    summaryDetailsEl.textContent = todaySummaryObj.details || "";

    const openReviews = state.reviews.filter((r) => !r.resolved);
    const banner = document.getElementById("review-banner");
    banner.hidden = openReviews.length === 0;
    if (!banner.hidden) {
      document.getElementById("review-banner-title").textContent =
        `${openReviews.length} uncertain update${openReviews.length === 1 ? "" : "s"} awaiting review`;
    }

    for (const chip of document.querySelectorAll(".filter-chip[data-filter]")) {
      const selected = chip.dataset.filter === state.filter;
      chip.classList.toggle("is-selected", selected);
      chip.setAttribute("aria-pressed", String(selected));
    }

    const filtered = state.commitments
      .filter((c) => state.filter === "ALL" || c.status === state.filter)
      .sort((a, b) => {
        const rank = { CHANGED: 0, ACTIVE: 1, CANCELLED: 2 };
        return rank[a.status] - rank[b.status] || b.updatedAt - a.updatedAt;
      });

    const list = document.getElementById("commitment-list");
    const empty = document.getElementById("today-empty");
    list.replaceChildren();
    empty.hidden = filtered.length > 0;

    filtered.forEach((item, index) => {
      const li = document.createElement("li");
      li.className = `commitment-card ${item.status === "CHANGED" ? "is-changed" : item.status === "CANCELLED" ? "is-cancelled" : ""}`;
      li.style.setProperty("--step", String(index));

      const badgeClass =
        item.status === "CHANGED" ? "badge-changed" : item.status === "CANCELLED" ? "badge-cancelled" : "badge-active";
      const badgeLabel =
        item.status === "CHANGED"
          ? item.changeCount > 1
            ? `⇄ Changed ×${item.changeCount}`
            : "⇄ Changed"
          : item.status === "CANCELLED"
            ? "✕ Cancelled"
            : "✓ On Track";

      const top = document.createElement("div");
      top.className = "card-top";
      const title = document.createElement("h3");
      title.className = "card-title";
      title.textContent = item.title;
      const badge = document.createElement("span");
      badge.className = `badge ${badgeClass}`;
      badge.textContent = badgeLabel;
      top.append(title, badge);
      li.append(top);

      const schedule = document.createElement("div");
      schedule.className = "schedule-line";
      schedule.textContent = `◷ ${formatDateLabel(item.dateIso)}${item.time24 ? " • " + formatTimeLabel(item.time24) : ""}`;
      li.append(schedule);

      if (item.venue) {
        const venue = document.createElement("div");
        venue.className = "venue-line";
        venue.textContent = `⌖ ${item.venue}`;
        li.append(venue);
      }

      if (item.lastChangedSummary) {
        const diff = document.createElement("div");
        diff.className = "diff-strip";
        diff.textContent = item.lastChangedSummary;
        li.append(diff);
      }

      const footer = document.createElement("div");
      footer.className = "card-footer";
      const origin = document.createElement("span");
      origin.textContent = `${APP_LABELS[item.appPackage] || item.appPackage} • ${item.chatLabel}`;
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "link-btn";
      btn.textContent = "Proof & Timeline →";
      btn.addEventListener("click", () => openDetailDialog(item.id));
      footer.append(origin, btn);
      li.append(footer);

      list.append(li);
    });
  }

  function renderReviews() {
    const open = state.reviews.filter((r) => !r.resolved);
    const list = document.getElementById("review-list");
    const empty = document.getElementById("review-empty");
    list.replaceChildren();
    empty.hidden = open.length > 0;

    open.forEach((rev, index) => {
      const li = document.createElement("li");
      li.className = "commitment-card is-changed";
      li.style.setProperty("--step", String(index));

      const top = document.createElement("div");
      top.className = "card-top";
      const title = document.createElement("h3");
      title.className = "card-title";
      title.textContent = rev.suggestedTitle;
      const badge = document.createElement("span");
      badge.className = "badge badge-changed";
      badge.textContent = "⚠ Needs Review";
      top.append(title, badge);
      li.append(top);

      const reason = document.createElement("div");
      reason.className = "diff-strip";
      reason.textContent = rev.reason;
      li.append(reason);

      const proof = document.createElement("div");
      proof.className = "proof-box";
      const who = document.createElement("div");
      who.className = "muted";
      who.textContent = `${rev.sender} in ${rev.chatLabel} (${formatTimestamp(rev.messageTimestamp)})`;
      const quote = document.createElement("p");
      quote.className = "proof-quote";
      quote.textContent = `"${rev.sourceMessage}"`;
      const proposed = document.createElement("div");
      proposed.className = "muted";
      proposed.textContent = `Proposed (${rev.proposedAction}): ${formatSchedule(rev.proposedDateIso, rev.proposedTime24, rev.proposedVenue)}`;
      proof.append(who, quote, proposed);
      li.append(proof);

      const sameChatPlans = state.commitments.filter((c) => c.chatKey === rev.chatKey && c.status !== "CANCELLED");
      const actions = document.createElement("div");
      actions.className = "review-actions";

      for (const plan of sameChatPlans) {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = plan.id === rev.candidateId ? "btn btn-primary" : "btn btn-secondary";
        btn.textContent = `Update "${plan.title}"`;
        btn.addEventListener("click", () => {
          if (rev.proposedAction === "CANCELLED") {
            const oldS = formatSchedule(plan.dateIso, plan.time24, plan.venue);
            const prevStatus = plan.status;
            plan.status = "CANCELLED";
            plan.changeCount += 1;
            plan.lastChangedSummary = `${oldS} → Cancelled`;
            state.changes.push({
              id: state.nextId++,
              commitmentId: plan.id,
              action: "CANCELLED",
              fieldChanged: "STATUS",
              oldValue: oldS,
              newValue: "Cancelled",
              rawOldValue: prevStatus,
              rawNewValue: "CANCELLED",
              sourceMessage: rev.sourceMessage,
              sender: rev.sender,
              messageTimestamp: rev.messageTimestamp,
            });
          } else {
            applyUpdateOnState(
              state,
              plan,
              { dateIso: rev.proposedDateIso, time24: rev.proposedTime24, venue: rev.proposedVenue },
              { text: rev.sourceMessage, sender: rev.sender, timestampMs: rev.messageTimestamp }
            );
          }
          rev.resolved = true;
          render();
        });
        actions.append(btn);
      }

      const createBtn = document.createElement("button");
      createBtn.type = "button";
      createBtn.className = "btn btn-secondary";
      createBtn.textContent = "Create New";
      createBtn.addEventListener("click", () => {
        const id = state.nextId++;
        const c = {
          id,
          title: rev.suggestedTitle,
          normalizedTitle: normalizeTitle(rev.suggestedTitle),
          dateIso: rev.proposedDateIso,
          time24: rev.proposedTime24,
          venue: rev.proposedVenue,
          chatKey: rev.chatKey,
          chatLabel: rev.chatLabel,
          appPackage: rev.appPackage,
          status: "ACTIVE",
          changeCount: 0,
          lastChangedSummary: null,
          updatedAt: rev.messageTimestamp,
        };
        state.commitments.push(c);
        state.changes.push({
          id: state.nextId++,
          commitmentId: id,
          action: "NEW",
          fieldChanged: "CREATED",
          oldValue: null,
          newValue: formatSchedule(c.dateIso, c.time24, c.venue),
          sourceMessage: rev.sourceMessage,
          sender: rev.sender,
          messageTimestamp: rev.messageTimestamp,
        });
        rev.resolved = true;
        render();
      });

      const dismissBtn = document.createElement("button");
      dismissBtn.type = "button";
      dismissBtn.className = "btn btn-ghost-danger";
      dismissBtn.textContent = "Dismiss";
      dismissBtn.addEventListener("click", () => {
        rev.resolved = true;
        render();
      });

      actions.append(createBtn, dismissBtn);
      li.append(actions);
      list.append(li);
    });
  }

  function renderSetup() {
    const appContainer = document.getElementById("app-toggles");
    appContainer.replaceChildren();
    for (const [pkg, label] of Object.entries(APP_LABELS)) {
      const btn = document.createElement("button");
      btn.type = "button";
      const enabled = state.enabledApps.has(pkg);
      btn.className = `filter-chip ${enabled ? "is-selected" : ""}`;
      btn.setAttribute("aria-pressed", String(enabled));
      btn.textContent = `${enabled ? "✓ " : ""}${label}`;
      btn.addEventListener("click", () => {
        if (state.enabledApps.has(pkg)) state.enabledApps.delete(pkg);
        else state.enabledApps.add(pkg);
        renderSetup();
        savePersistedState(state);
      });
      appContainer.append(btn);
    }

    document.getElementById("strict-filter-checkbox").checked = state.strictChatFilter;
    document.getElementById("strict-filter-hint").textContent = state.strictChatFilter
      ? "Only listed chats are processed."
      : "All chats from enabled apps are processed (recommended for quick demo testing).";

    const allowlist = document.getElementById("chat-allowlist");
    allowlist.replaceChildren();
    for (const chat of state.allowedChats) {
      const li = document.createElement("li");
      li.className = "allowlist-chip";
      const span = document.createElement("span");
      span.textContent = chat;
      const remove = document.createElement("button");
      remove.type = "button";
      remove.textContent = "×";
      remove.setAttribute("aria-label", `Remove ${chat}`);
      remove.addEventListener("click", () => {
        state.allowedChats = state.allowedChats.filter((c) => c !== chat);
        renderSetup();
        savePersistedState(state);
      });
      li.append(span, remove);
      allowlist.append(li);
    }
  }

  function renderLog() {
    const list = document.getElementById("pipeline-log");
    list.replaceChildren();
    state.log.slice(0, 20).forEach((entry, index) => {
      const li = document.createElement("li");
      li.className = "log-item";
      li.style.setProperty("--step", String(index));
      const outcome = document.createElement("span");
      outcome.className = "log-outcome";
      outcome.textContent = entry.label;
      const msg = document.createElement("span");
      msg.textContent = `[${entry.chatTitle}] ${entry.text}`;
      li.append(outcome, msg);
      list.append(li);
    });
  }

  function openDetailDialog(commitmentId, keepOpen = false) {
    const commitment = state.commitments.find((c) => c.id === commitmentId);
    if (!commitment) return;
    currentDetailCommitmentId = commitmentId;
    const history = state.changes
      .filter((ch) => ch.commitmentId === commitmentId)
      .sort((a, b) => b.id - a.id);

    document.getElementById("detail-title").textContent = commitment.title;
    document.getElementById("detail-subtitle").textContent =
      `${APP_LABELS[commitment.appPackage] || "Manual / Shared"} • ${commitment.chatLabel}`;

    const summary = document.getElementById("detail-current-card");
    summary.replaceChildren();
    const sLine = document.createElement("div");
    sLine.className = "schedule-line";
    sLine.textContent = formatSchedule(commitment.dateIso, commitment.time24, commitment.venue);
    const stLine = document.createElement("div");
    stLine.className = "muted";
    stLine.textContent = `Status: ${commitment.status} (${commitment.changeCount} change${commitment.changeCount === 1 ? "" : "s"})`;
    summary.append(sLine, stLine);

    const timeline = document.getElementById("detail-timeline");
    timeline.replaceChildren();
    history.forEach((ch, index) => {
      const li = document.createElement("li");
      li.className = "timeline-item";
      li.style.setProperty("--step", String(index));

      const head = document.createElement("div");
      head.className = "row-between";
      const badge = document.createElement("span");
      badge.className = `badge ${ch.action === "CANCELLED" ? "badge-cancelled" : ch.action === "NEW" ? "badge-active" : "badge-changed"}`;
      badge.textContent = ch.action === "NEW" ? "CREATED" : `${ch.fieldChanged} ${ch.action}`;
      const time = document.createElement("span");
      time.className = "muted";
      time.textContent = formatTimestamp(ch.messageTimestamp);
      head.append(badge, time);
      li.append(head);

      if (ch.oldValue && ch.newValue) {
        const diff = document.createElement("div");
        diff.className = "diff-values";
        const oldSpan = document.createElement("span");
        oldSpan.className = "old-val";
        oldSpan.textContent = ch.oldValue;
        const arrow = document.createElement("span");
        arrow.textContent = "→";
        const newSpan = document.createElement("span");
        newSpan.className = "new-val";
        newSpan.textContent = ch.newValue;
        diff.append(oldSpan, arrow, newSpan);
        li.append(diff);
      } else if (ch.newValue) {
        const val = document.createElement("div");
        val.className = "schedule-line";
        val.textContent = ch.newValue;
        li.append(val);
      }

      const proof = document.createElement("div");
      proof.className = "proof-box";
      const sender = document.createElement("div");
      sender.className = "muted";
      sender.textContent = `${ch.sender} • Source Proof`;
      const quote = document.createElement("p");
      quote.className = "proof-quote";
      quote.textContent = `"${ch.sourceMessage}"`;
      proof.append(sender, quote);
      li.append(proof);

      if (ch.action !== "NEW" && ch.action !== "REVERTED") {
        const actRow = document.createElement("div");
        actRow.className = "timeline-actions";
        const revertBtn = document.createElement("button");
        revertBtn.type = "button";
        revertBtn.className = "btn btn-secondary";
        revertBtn.textContent = "Revert Change";
        revertBtn.addEventListener("click", () => {
          if (revertChangeOnState(state, commitment.id, ch.id)) {
            render();
            openDetailDialog(commitment.id, true);
          }
        });
        actRow.append(revertBtn);
        li.append(actRow);
      }

      timeline.append(li);
    });

    const dialog = document.getElementById("detail-dialog");
    if (!keepOpen && !dialog.open) {
      dialog.removeAttribute("data-closing");
      dialog.showModal();
    }
  }

  function setPickerFieldValue(input, isoVal, mode) {
    input.dataset.value = isoVal || "";
    if (!isoVal) {
      input.value = "";
      return;
    }
    if (mode === "datetime") {
      const [dPart, tPart] = isoVal.split("T");
      input.value = `${formatDateLabel(dPart)} • ${formatTimeLabel(tPart)}`;
    } else if (mode === "date") {
      input.value = formatDateLabel(isoVal);
    } else {
      input.value = formatTimeLabel(isoVal);
    }
  }

  function getPickerFieldValue(id) {
    const el = document.getElementById(id);
    return el?.dataset?.value || el?.value || "";
  }

  function openPlanFormDialog(commitmentToEdit = null) {
    editingCommitmentId = commitmentToEdit ? commitmentToEdit.id : null;
    document.getElementById("plan-form-title").textContent = commitmentToEdit ? "Edit Commitment" : "Add Commitment";
    document.getElementById("plan-form-subtitle").textContent = commitmentToEdit
      ? "Changes are logged in the plan timeline"
      : "Saved locally in browser storage";
    document.getElementById("plan-title-input").value = commitmentToEdit ? commitmentToEdit.title : "";
    setPickerFieldValue(document.getElementById("plan-date-input"), commitmentToEdit?.dateIso || "", "date");
    setPickerFieldValue(document.getElementById("plan-time-input"), commitmentToEdit?.time24 || "", "time");
    document.getElementById("plan-venue-input").value = commitmentToEdit?.venue || "";
    document.getElementById("plan-chat-field").hidden = Boolean(commitmentToEdit);
    const dialog = document.getElementById("plan-form-dialog");
    dialog.removeAttribute("data-closing");
    dialog.showModal();
  }

  // --- Custom Palette Calendar -> Sequential Analog Clock Picker ---
  const dtDialog = document.getElementById("datetime-picker-dialog");
  const pickerState = {
    targetMode: "datetime", // "datetime" (#msg-timestamp) or "plan" (#plan-date-input / #plan-time-input)
    stage: "date",          // "date" -> "clock"
    clockMode: "hour",      // "hour" -> "minute"
    viewYear: new Date().getFullYear(),
    viewMonth: new Date().getMonth(), // 0..11
    selectedDateIso: null,
    hour12: 6,
    minute: 0,
    ampm: "PM",
    onCommit: null,
  };

  function getTodayLocalIso() {
    const now = new Date();
    const y = now.getFullYear();
    const m = String(now.getMonth() + 1).padStart(2, "0");
    const d = String(now.getDate()).padStart(2, "0");
    return `${y}-${m}-${d}`;
  }

  function getSelectedTime24() {
    let h24 = pickerState.hour12 % 12;
    if (pickerState.ampm === "PM") h24 += 12;
    return `${String(h24).padStart(2, "0")}:${String(pickerState.minute).padStart(2, "0")}`;
  }

  function openDatetimePicker({ mode, initialDateIso, initialTime24, onCommit }) {
    const todayIso = getTodayLocalIso();
    const dateToUse = initialDateIso || "";
    const baseParts = (dateToUse || todayIso).split("-").map(Number);
    pickerState.targetMode = mode;
    pickerState.stage = "date"; // Always start at calendar date first!
    pickerState.clockMode = "hour";
    pickerState.viewYear = baseParts[0];
    pickerState.viewMonth = baseParts[1] - 1;
    pickerState.selectedDateIso = dateToUse || null;
    pickerState.onCommit = onCommit;

    if (initialTime24 && /^\d{2}:\d{2}$/.test(initialTime24)) {
      const [hh, mm] = initialTime24.split(":").map(Number);
      pickerState.ampm = hh >= 12 ? "PM" : "AM";
      pickerState.hour12 = hh % 12 === 0 ? 12 : hh % 12;
      pickerState.minute = mm;
    } else {
      const now = new Date();
      const hh = now.getHours();
      pickerState.ampm = hh >= 12 ? "PM" : "AM";
      pickerState.hour12 = hh % 12 === 0 ? 12 : hh % 12;
      pickerState.minute = Math.floor(now.getMinutes() / 5) * 5;
    }

    renderDatetimePicker();
    dtDialog.removeAttribute("data-closing");
    dtDialog.showModal();
  }

  function renderDatetimePicker() {
    const stageDate = document.getElementById("picker-stage-date");
    const stageClock = document.getElementById("picker-stage-clock");
    const isDateStage = pickerState.stage === "date";
    stageDate.hidden = !isDateStage;
    stageClock.hidden = isDateStage;

    document.getElementById("dt-picker-title").textContent = isDateStage ? "Select Date" : "Select Time";
    document.getElementById("dt-picker-subtitle").textContent = isDateStage
      ? "Step 1 of 2 • Choose a date to open the clock"
      : `Step 2 of 2 • ${pickerState.clockMode === "hour" ? "Pick hour on clock" : "Pick minute on clock"}`;

    if (isDateStage) {
      renderCalendarGrid();
    } else {
      renderClockFace();
    }
  }

  function renderCalendarGrid() {
    const monthDate = new Date(pickerState.viewYear, pickerState.viewMonth, 1);
    const monthName = new Intl.DateTimeFormat("en-US", { month: "long", year: "numeric" }).format(monthDate);
    document.getElementById("cal-month-label").textContent = monthName;

    const grid = document.getElementById("cal-grid");
    grid.replaceChildren();
    const todayIso = getTodayLocalIso();
    const firstDow = monthDate.getDay();
    const gridStart = new Date(pickerState.viewYear, pickerState.viewMonth, 1 - firstDow);

    for (let i = 0; i < 42; i++) {
      const cellDate = new Date(gridStart.getFullYear(), gridStart.getMonth(), gridStart.getDate() + i);
      const iso = `${cellDate.getFullYear()}-${String(cellDate.getMonth() + 1).padStart(2, "0")}-${String(cellDate.getDate()).padStart(2, "0")}`;
      const outside = cellDate.getMonth() !== pickerState.viewMonth;
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "cal-day";
      if (outside) btn.classList.add("is-outside");
      if (iso === todayIso) btn.classList.add("is-today");
      if (iso === pickerState.selectedDateIso) btn.classList.add("is-selected");
      btn.textContent = String(cellDate.getDate());
      btn.setAttribute("aria-label", formatDateLabel(iso));
      btn.setAttribute("aria-pressed", String(iso === pickerState.selectedDateIso));
      btn.addEventListener("click", () => {
        pickerState.selectedDateIso = iso;
        pickerState.stage = "clock";
        pickerState.clockMode = "hour";
        renderDatetimePicker();
      });
      grid.append(btn);
    }

    const nextClockBtn = document.getElementById("cal-next-clock-btn");
    nextClockBtn.hidden = !pickerState.selectedDateIso;
  }

  function renderClockFace() {
    document.getElementById("clock-date-pill").textContent = formatDateLabel(pickerState.selectedDateIso || getTodayLocalIso());
    const hrBtn = document.getElementById("clock-hour-btn");
    const minBtn = document.getElementById("clock-minute-btn");
    hrBtn.textContent = String(pickerState.hour12).padStart(2, "0");
    minBtn.textContent = String(pickerState.minute).padStart(2, "0");
    hrBtn.classList.toggle("is-active", pickerState.clockMode === "hour");
    minBtn.classList.toggle("is-active", pickerState.clockMode === "minute");
    hrBtn.setAttribute("aria-pressed", String(pickerState.clockMode === "hour"));
    minBtn.setAttribute("aria-pressed", String(pickerState.clockMode === "minute"));

    const amBtn = document.getElementById("clock-am-btn");
    const pmBtn = document.getElementById("clock-pm-btn");
    amBtn.classList.toggle("is-active", pickerState.ampm === "AM");
    pmBtn.classList.toggle("is-active", pickerState.ampm === "PM");
    amBtn.setAttribute("aria-pressed", String(pickerState.ampm === "AM"));
    pmBtn.setAttribute("aria-pressed", String(pickerState.ampm === "PM"));

    const angleDeg =
      pickerState.clockMode === "hour"
        ? (pickerState.hour12 % 12) * 30
        : pickerState.minute * 6;
    document.getElementById("clock-hand").style.transform = `rotate(${angleDeg}deg)`;

    const container = document.getElementById("clock-numbers");
    container.replaceChildren();
    const radius = 94;
    const center = 126;

    for (let i = 0; i < 12; i++) {
      const value = pickerState.clockMode === "hour" ? (i === 0 ? 12 : i) : i * 5;
      const rad = ((i * 30 - 90) * Math.PI) / 180;
      const x = center + radius * Math.cos(rad);
      const y = center + radius * Math.sin(rad);
      const isSelected =
        pickerState.clockMode === "hour"
          ? value === pickerState.hour12
          : value === pickerState.minute;
      const numBtn = document.createElement("button");
      numBtn.type = "button";
      numBtn.className = `clock-num${isSelected ? " is-selected" : ""}`;
      numBtn.style.left = `${x}px`;
      numBtn.style.top = `${y}px`;
      numBtn.textContent = pickerState.clockMode === "hour" ? String(value) : String(value).padStart(2, "0");
      numBtn.setAttribute(
        "aria-label",
        pickerState.clockMode === "hour" ? `${value} o'clock` : `${String(value).padStart(2, "0")} minutes`
      );
      numBtn.addEventListener("keydown", (e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          if (pickerState.clockMode === "hour") {
            pickerState.hour12 = value;
            pickerState.clockMode = "minute";
          } else {
            pickerState.minute = value;
          }
          renderDatetimePicker();
        }
      });
      container.append(numBtn);
    }
  }

  function updateClockFromPointer(clientX, clientY) {
    const face = document.getElementById("clock-face");
    const rect = face.getBoundingClientRect();
    const cx = rect.left + rect.width / 2;
    const cy = rect.top + rect.height / 2;
    let deg = (Math.atan2(clientY - cy, clientX - cx) * 180) / Math.PI + 90;
    if (deg < 0) deg += 360;

    if (pickerState.clockMode === "hour") {
      let hr = Math.round(deg / 30) % 12;
      if (hr === 0) hr = 12;
      pickerState.hour12 = hr;
    } else {
      let min = Math.round(deg / 6) % 60;
      pickerState.minute = min;
    }
    renderClockFace();
  }

  const clockFaceEl = document.getElementById("clock-face");
  let clockDragging = false;
  clockFaceEl.addEventListener("pointerdown", (e) => {
    clockDragging = true;
    clockFaceEl.setPointerCapture?.(e.pointerId);
    updateClockFromPointer(e.clientX, e.clientY);
  });
  clockFaceEl.addEventListener("pointermove", (e) => {
    if (!clockDragging) return;
    updateClockFromPointer(e.clientX, e.clientY);
  });
  clockFaceEl.addEventListener("pointerup", (e) => {
    if (!clockDragging) return;
    clockDragging = false;
    updateClockFromPointer(e.clientX, e.clientY);
    if (pickerState.clockMode === "hour") {
      pickerState.clockMode = "minute";
      renderDatetimePicker();
    }
  });

  document.getElementById("cal-prev-month").addEventListener("click", () => {
    pickerState.viewMonth -= 1;
    if (pickerState.viewMonth < 0) {
      pickerState.viewMonth = 11;
      pickerState.viewYear -= 1;
    }
    renderCalendarGrid();
  });
  document.getElementById("cal-next-month").addEventListener("click", () => {
    pickerState.viewMonth += 1;
    if (pickerState.viewMonth > 11) {
      pickerState.viewMonth = 0;
      pickerState.viewYear += 1;
    }
    renderCalendarGrid();
  });
  document.getElementById("cal-today-btn").addEventListener("click", () => {
    const todayIso = getTodayLocalIso();
    pickerState.selectedDateIso = todayIso;
    const [y, m] = todayIso.split("-").map(Number);
    pickerState.viewYear = y;
    pickerState.viewMonth = m - 1;
    pickerState.stage = "clock";
    pickerState.clockMode = "hour";
    renderDatetimePicker();
  });
  document.getElementById("cal-next-clock-btn").addEventListener("click", () => {
    if (!pickerState.selectedDateIso) pickerState.selectedDateIso = getTodayLocalIso();
    pickerState.stage = "clock";
    pickerState.clockMode = "hour";
    renderDatetimePicker();
  });
  document.getElementById("cal-clear-btn").addEventListener("click", async () => {
    if (pickerState.onCommit) pickerState.onCommit("", "");
    await closeTopLayer(dtDialog);
  });
  document.getElementById("clock-clear-btn").addEventListener("click", async () => {
    if (pickerState.onCommit) pickerState.onCommit("", "");
    await closeTopLayer(dtDialog);
  });
  document.getElementById("clock-back-date-btn").addEventListener("click", () => {
    pickerState.stage = "date";
    renderDatetimePicker();
  });
  document.getElementById("clock-hour-btn").addEventListener("click", () => {
    pickerState.clockMode = "hour";
    renderDatetimePicker();
  });
  document.getElementById("clock-minute-btn").addEventListener("click", () => {
    pickerState.clockMode = "minute";
    renderDatetimePicker();
  });
  document.getElementById("clock-am-btn").addEventListener("click", () => {
    pickerState.ampm = "AM";
    renderClockFace();
  });
  document.getElementById("clock-pm-btn").addEventListener("click", () => {
    pickerState.ampm = "PM";
    renderClockFace();
  });
  document.getElementById("clock-confirm-btn").addEventListener("click", async () => {
    const finalDate = pickerState.selectedDateIso || getTodayLocalIso();
    const finalTime = getSelectedTime24();
    if (pickerState.onCommit) pickerState.onCommit(finalDate, finalTime);
    await closeTopLayer(dtDialog);
  });

  document.getElementById("msg-timestamp").addEventListener("click", () => {
    const raw = getPickerFieldValue("msg-timestamp");
    const [d, t] = raw.includes("T") ? raw.split("T") : ["", ""];
    openDatetimePicker({
      mode: "datetime",
      initialDateIso: d,
      initialTime24: t,
      onCommit: (dateIso, time24) => {
        const el = document.getElementById("msg-timestamp");
        setPickerFieldValue(el, dateIso && time24 ? `${dateIso}T${time24}` : "", "datetime");
      },
    });
  });

  const openPlanDateTimePicker = () => {
    openDatetimePicker({
      mode: "plan",
      initialDateIso: getPickerFieldValue("plan-date-input"),
      initialTime24: getPickerFieldValue("plan-time-input"),
      onCommit: (dateIso, time24) => {
        setPickerFieldValue(document.getElementById("plan-date-input"), dateIso, "date");
        setPickerFieldValue(document.getElementById("plan-time-input"), time24, "time");
      },
    });
  };
  document.getElementById("plan-date-input").addEventListener("click", openPlanDateTimePicker);
  document.getElementById("plan-time-input").addEventListener("click", openPlanDateTimePicker);
  for (const trigger of document.querySelectorAll(".picker-trigger")) {
    trigger.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        trigger.click();
      }
    });
  }

  // --- Event Listeners ---
  for (const btn of document.querySelectorAll(".nav-btn")) {
    btn.addEventListener("click", () => {
      state.activeView = btn.dataset.view;
      render();
    });
  }

  document.getElementById("open-review-from-banner").addEventListener("click", () => {
    state.activeView = "review";
    render();
  });

  document.getElementById("open-add-plan-btn").addEventListener("click", () => {
    openPlanFormDialog(null);
  });

  const openImportChatDialog = () => {
    const dlg = document.getElementById("import-chat-dialog");
    dlg.removeAttribute("data-closing");
    dlg.showModal();
  };
  document.getElementById("open-import-chat-btn").addEventListener("click", openImportChatDialog);
  document.getElementById("setup-import-chat-btn").addEventListener("click", openImportChatDialog);

  document.getElementById("import-chat-file-input").addEventListener("change", (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const inferred = inferChatLabelFromFilename(file.name);
    if (inferred) document.getElementById("import-chat-label").value = inferred;
    if (/mac-messages/i.test(file.name)) {
      document.getElementById("import-chat-app").value = "com.google.android.apps.messaging";
    }
    const reader = new FileReader();
    reader.onload = () => {
      document.getElementById("import-chat-text").value = String(reader.result || "");
      e.target.value = "";
    };
    reader.readAsText(file);
  });

  document.getElementById("import-chat-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const appPackage = document.getElementById("import-chat-app").value;
    const chatTitle = document.getElementById("import-chat-label").value.trim() || "Imported Chat";
    const rawText = document.getElementById("import-chat-text").value;
    if (!rawText.trim()) return;
    const stats = importRealChatOnState(state, rawText, { appPackage, chatTitle });
    state.log.unshift({
      chatTitle,
      text: `Real chat import (${stats.total} messages)`,
      label: `${stats.created} created, ${stats.updated} updated, ${stats.reviews} review`,
    });
    const statusEl = document.getElementById("real-import-status");
    if (statusEl) {
      statusEl.hidden = false;
      statusEl.textContent = `Processed ${stats.total} messages: ${stats.created} created, ${stats.updated} updated, ${stats.reviews} review, ${stats.skipped} skipped.`;
    }
    document.getElementById("import-chat-text").value = "";
    await closeTopLayer(document.getElementById("import-chat-dialog"));
    render();
  });

  document.getElementById("detail-edit-btn").addEventListener("click", async () => {
    const item = state.commitments.find((c) => c.id === currentDetailCommitmentId);
    if (!item) return;
    await closeTopLayer(document.getElementById("detail-dialog"));
    openPlanFormDialog(item);
  });

  document.getElementById("plan-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const title = document.getElementById("plan-title-input").value;
    const dateIso = getPickerFieldValue("plan-date-input");
    const time24 = getPickerFieldValue("plan-time-input");
    const venue = document.getElementById("plan-venue-input").value;
    const chatLabel = document.getElementById("plan-chat-input").value;
    if (editingCommitmentId !== null) {
      editCommitmentOnState(state, editingCommitmentId, { title, dateIso, time24, venue });
    } else {
      createManualCommitmentOnState(state, { title, dateIso, time24, venue, chatLabel });
    }
    await closeTopLayer(document.getElementById("plan-form-dialog"));
    render();
  });

  document.getElementById("export-json-btn").addEventListener("click", () => {
    const jsonText = exportBackupJson(state);
    const blob = new Blob([jsonText], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = "stillon-web-backup.json";
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
    const status = document.getElementById("backup-status");
    status.hidden = false;
    status.textContent = `Exported ${state.commitments.length} commitments & ${state.changes.length} timeline entries.`;
  });

  document.getElementById("import-json-input").addEventListener("change", (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const status = document.getElementById("backup-status");
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const count = importBackupJsonOnState(state, String(reader.result || ""));
        status.hidden = false;
        status.textContent = `Imported ${count} commitments from ${file.name}.`;
        render();
      } catch (err) {
        status.hidden = false;
        status.textContent = `Import failed: ${err.message || "invalid JSON"}`;
      }
      e.target.value = "";
    };
    reader.readAsText(file);
  });

  for (const chip of document.querySelectorAll(".filter-chip[data-filter]")) {
    chip.addEventListener("click", () => {
      state.filter = chip.dataset.filter;
      renderToday();
      savePersistedState(state);
    });
  }

  document.getElementById("strict-filter-checkbox").addEventListener("change", (e) => {
    state.strictChatFilter = e.target.checked;
    renderSetup();
    savePersistedState(state);
  });

  document.getElementById("add-chat-form").addEventListener("submit", (e) => {
    e.preventDefault();
    const input = document.getElementById("new-chat-input");
    const val = input.value.trim();
    if (val && !state.allowedChats.some((c) => c.toLowerCase() === val.toLowerCase())) {
      state.allowedChats.push(val);
      input.value = "";
      renderSetup();
      savePersistedState(state);
    }
  });

  document.getElementById("custom-message-form").addEventListener("submit", (e) => {
    e.preventDefault();
    const appPackage = document.getElementById("msg-app").value;
    const chatTitle = document.getElementById("msg-chat").value.trim() || "CSE Final Year";
    const sender = document.getElementById("msg-sender").value.trim() || "Friend";
    const tsRaw = getPickerFieldValue("msg-timestamp");
    const tsMatch = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(tsRaw);
    const parsedTs = tsMatch
      ? new Date(Number(tsMatch[1]), Number(tsMatch[2]) - 1, Number(tsMatch[3]), Number(tsMatch[4]), Number(tsMatch[5])).getTime()
      : NaN;
    const timestampMs = Number.isFinite(parsedTs) ? parsedTs : Date.now();
    const textEl = document.getElementById("msg-text");
    const text = textEl.value.trim();
    if (!text) return;
    processMessage({ appPackage, chatTitle, sender, text, timestampMs });
    textEl.value = "";
    render();
  });

  document.getElementById("msg-text").addEventListener("keydown", (e) => {
    if (e.isComposing || e.keyCode === 229) return;
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      document.getElementById("custom-message-form").requestSubmit();
    }
  });

  for (const btn of document.querySelectorAll(".scenario-btn")) {
    btn.addEventListener("click", () => {
      const now = Date.now();
      const scenarios = {
        shift: [
          { appPackage: "com.whatsapp", chatTitle: "CSE Final Year", sender: "Dr. Priya", text: "Review on Friday 10 AM", timestampMs: now },
          { appPackage: "com.whatsapp", chatTitle: "CSE Final Year", sender: "Karthik", text: "Review shifted to Monday", timestampMs: now + 180000 },
        ],
        tanglish: [
          { appPackage: "com.whatsapp", chatTitle: "Project Team", sender: "Arun", text: "naalaiku 4 maniku demo iruku in Lab 1", timestampMs: now },
          { appPackage: "com.whatsapp", chatTitle: "Project Team", sender: "Arun", text: "demo Room 302 ku shift aayiduchu", timestampMs: now + 240000 },
        ],
        conflict: [
          { appPackage: "com.whatsapp", chatTitle: "Lab Group", sender: "Lead", text: "Sprint Review on Friday 10 AM", timestampMs: now },
          { appPackage: "com.whatsapp", chatTitle: "Lab Group", sender: "Lead", text: "Design Review on Thursday 2 PM", timestampMs: now + 150000 },
          { appPackage: "com.whatsapp", chatTitle: "Lab Group", sender: "Lead", text: "Review shifted to Monday", timestampMs: now + 300000 },
        ],
        cancel_dedupe: [
          { appPackage: "com.whatsapp", chatTitle: "Standup", sender: "Maya", text: "Team standup today 10:30 AM", timestampMs: now },
          { appPackage: "com.whatsapp", chatTitle: "Standup", sender: "Maya", text: "Team standup cancelled today", timestampMs: now + 180000 },
          { appPackage: "com.whatsapp", chatTitle: "Standup", sender: "Maya", text: "Team standup cancelled today", timestampMs: now + 185000 },
        ],
      };
      const batch = scenarios[btn.dataset.scenario] || [];
      for (const m of batch) processMessage(m);
      render();
    });
  }

  document.getElementById("clear-all-btn").addEventListener("click", () => {
    state.commitments = [];
    state.changes = [];
    state.reviews = [];
    state.processedFingerprints.clear();
    state.log = [];
    render();
  });

  // Top-layer exit fallback for browsers without discrete display/overlay transitions
  let supportsDisplayTransition;
  function canTransitionDisplay() {
    if (supportsDisplayTransition !== undefined) return supportsDisplayTransition;
    if (!window.CSS?.supports?.("transition-behavior", "allow-discrete") || !document.body) {
      return false;
    }
    const probe = document.createElement("div");
    probe.style.cssText = "transition: display 1s allow-discrete !important; display: block;";
    document.body.appendChild(probe);
    getComputedStyle(probe).display;
    probe.style.display = "none";
    supportsDisplayTransition = getComputedStyle(probe).display === "block";
    probe.remove();
    return supportsDisplayTransition;
  }

  function supportsTopLayerExit() {
    return Boolean(window.CSS?.supports?.("overlay", "auto") && canTransitionDisplay());
  }

  async function closeTopLayer(dialog) {
    if (!dialog.open) return;
    if (!supportsTopLayerExit()) {
      dialog.setAttribute("data-closing", "");
      const animations = dialog.getAnimations({ subtree: true });
      if (animations.length > 0) {
        await Promise.race([
          Promise.allSettled(animations.map((a) => a.finished)),
          new Promise((r) => setTimeout(r, 2600)),
        ]);
      }
      if (!dialog.hasAttribute("data-closing")) return;
      dialog.removeAttribute("data-closing");
    }
    dialog.close();
  }

  for (const dlg of document.querySelectorAll("dialog")) {
    dlg.addEventListener("cancel", (e) => {
      if (!supportsTopLayerExit()) {
        e.preventDefault();
        closeTopLayer(dlg);
      }
    });
    dlg.querySelector('form[method="dialog"]')?.addEventListener("submit", (e) => {
      if (!supportsTopLayerExit()) {
        e.preventDefault();
        closeTopLayer(dlg);
      }
    });
  }

  setInterval(() => {
    if (state.activeView === "today") renderToday();
  }, 60000);

  if (!("closedBy" in HTMLDialogElement.prototype)) {
    const outside = (e, dialog) => {
      const r = dialog.getBoundingClientRect();
      return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
    };
    for (const dialog of document.querySelectorAll('dialog[closedby="any"]')) {
      let pressedOutside = false;
      dialog.addEventListener("pointerdown", (e) => {
        pressedOutside = outside(e, dialog);
      });
      dialog.addEventListener("pointerup", (e) => {
        if (pressedOutside && outside(e, dialog)) closeTopLayer(dialog);
      });
    }
  }

  render();
})();
