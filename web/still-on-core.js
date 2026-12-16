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

  function extractTitle(raw, existingTitles, allowExistingOverride = true) {
    const lower = raw.toLowerCase();
    if (allowExistingOverride) {
      const sorted = [...existingTitles].sort((a, b) => b.length - a.length);
      for (const candidate of sorted) {
        const c = candidate.trim().toLowerCase();
        if (c.length >= 3 && new RegExp(`\\b${c.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}\\b`, "i").test(lower)) {
          return candidate;
        }
      }
    }
    const LEADING_TEMPORAL =
      /^\s*(?:next\s+)?(?:today|tonight|tomorrow|tmrw|tmw|naalaiku|nalaiku|innaiku|inniku|iniku|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|tues|wed|thu|thurs|fri|sat|sun)(?:'s)?\s+/i;
    let working = raw
      .replace(/^\s*(hey|hi|hello|guys|team|all|fyi|update|note|reminder)[:!,\s-]+/i, "")
      .replace(LEADING_TEMPORAL, "")
      .trim();
    const cut = working.search(
      /\s+(?:is\s+|are\s+|has been\s+|got\s+)?(?:on|at|in|from|for|back on|scheduled|shifted|postponed|preponed|rescheduled|reinstated|moved|extended|pushed|delayed|updated|changed|cancel+ed|canceled|called off)\b|\s+->\s+/i
    );
    if (cut >= 2) working = working.slice(0, cut);
    working = working
      .replace(LEADING_TEMPORAL, "")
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
      const cleaned = kwMatch[0].trim().replace(LEADING_TEMPORAL, "").trim();
      if (cleaned.length >= 2) return toReadableTitle(cleaned);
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
        title: extractTitle(raw, existingTitles, false),
        dateIso,
        time24,
        venue,
        confidence: 0.42,
        reason: "Message is phrased as a question; needs confirmation",
      };
    }

    const title = extractTitle(raw, existingTitles, action !== "NEW");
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

  function tokenizeTitle(t) {
    const stop = new Set(["the", "for", "and", "with", "our", "your", "this", "that"]);
    return new Set(
      (t || "")
        .split(/\s+/)
        .filter((w) => (w.length >= 2 || /^\d+$/.test(w)) && !stop.has(w))
    );
  }

  function titleSimilarity(a, b) {
    if (!a || !b) return 0;
    if (a === b) return 1;
    const tokA = tokenizeTitle(a);
    const tokB = tokenizeTitle(b);
    const numsA = [...tokA].filter((w) => /^\d+$/.test(w));
    const numsB = [...tokB].filter((w) => /^\d+$/.test(w));
    if (numsA.length > 0 && numsB.length > 0 && numsA.join(",") !== numsB.join(",")) {
      return 0.2;
    }
    if (a.includes(b) || b.includes(a)) return 0.8;
    if (tokA.size === 0 || tokB.size === 0) return 0;
    let inter = 0;
    for (const x of tokA) if (tokB.has(x)) inter += 1;
    return inter / (tokA.size + tokB.size - inter);
  }

  function isSamePlanTitle(newTitle, existingNormalized) {
    const normNew = normalizeTitle(newTitle);
    if (!normNew || !existingNormalized) return false;
    if (normNew === existingNormalized) return true;
    const tokA = tokenizeTitle(normNew);
    const tokB = tokenizeTitle(existingNormalized);
    const numsA = [...tokA].filter((w) => /^\d+$/.test(w));
    const numsB = [...tokB].filter((w) => /^\d+$/.test(w));
    if (numsA.length > 0 && numsB.length > 0 && numsA.join(",") !== numsB.join(",")) {
      return false;
    }
    if (tokA.size === 0 || tokB.size === 0) return false;
    let inter = 0;
    for (const x of tokA) if (tokB.has(x)) inter += 1;
    return inter / (tokA.size + tokB.size - inter) >= 0.7;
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
      const fp = computeFingerprint(chatKey, message);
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
      const newTitle = extraction.title || "Upcoming Plan";
      if (top && isSamePlanTitle(newTitle, top.commitment.normalizedTitle)) {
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


  function sha256Hex(str) {
    // Pure JS UTF-8 + SHA-256 so browser and Node share identical synchronous fingerprints
    const utf8 = unescape(encodeURIComponent(String(str)));
    const bytes = [];
    for (let i = 0; i < utf8.length; i++) bytes.push(utf8.charCodeAt(i));
    const K = [
      0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
      0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
      0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
      0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
      0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
      0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
      0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
      0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2
    ];
    const H = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
    const bitLen = bytes.length * 8;
    bytes.push(0x80);
    while ((bytes.length % 64) !== 56) bytes.push(0);
    const hi = Math.floor(bitLen / 0x100000000);
    const lo = bitLen >>> 0;
    bytes.push((hi >>> 24) & 0xff,(hi >>> 16) & 0xff,(hi >>> 8) & 0xff,hi & 0xff);
    bytes.push((lo >>> 24) & 0xff,(lo >>> 16) & 0xff,(lo >>> 8) & 0xff,lo & 0xff);
    const w = new Array(64);
    for (let i = 0; i < bytes.length; i += 64) {
      for (let t = 0; t < 16; t++) {
        const j = i + t * 4;
        w[t] = (bytes[j] << 24) | (bytes[j+1] << 16) | (bytes[j+2] << 8) | bytes[j+3];
      }
      for (let t = 16; t < 64; t++) {
        const s0 = ((w[t-15] >>> 7) | (w[t-15] << 25)) ^ ((w[t-15] >>> 18) | (w[t-15] << 14)) ^ (w[t-15] >>> 3);
        const s1 = ((w[t-2] >>> 17) | (w[t-2] << 15)) ^ ((w[t-2] >>> 19) | (w[t-2] << 13)) ^ (w[t-2] >>> 10);
        w[t] = (w[t-16] + s0 + w[t-7] + s1) | 0;
      }
      let [a,b,c,d,e,f,g,h] = H;
      for (let t = 0; t < 64; t++) {
        const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7));
        const ch = (e & f) ^ ((~e) & g);
        const temp1 = (h + S1 + ch + K[t] + w[t]) | 0;
        const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10));
        const maj = (a & b) ^ (a & c) ^ (b & c);
        const temp2 = (S0 + maj) | 0;
        h = g; g = f; f = e; e = (d + temp1) | 0; d = c; c = b; b = a; a = (temp1 + temp2) | 0;
      }
      H[0]=(H[0]+a)|0; H[1]=(H[1]+b)|0; H[2]=(H[2]+c)|0; H[3]=(H[3]+d)|0;
      H[4]=(H[4]+e)|0; H[5]=(H[5]+f)|0; H[6]=(H[6]+g)|0; H[7]=(H[7]+h)|0;
    }
    return H.map((x) => (x >>> 0).toString(16).padStart(8, "0")).join("");
  }

  function computeFingerprint(chatKey, message) {
    const cleanSender = String(message.sender || "").trim().toLowerCase();
    const cleanText = String(message.text || "").trim().toLowerCase().replace(/\s+/g, " ");
    const bucket = Math.floor(Number(message.timestampMs || 0) / 120000);
    return sha256Hex(`${chatKey}|${cleanSender}|${cleanText}|${bucket}`);
  }

  function serializeState(st) {
    return {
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
  }

  function hydrateState(parsed) {
    const fallback = createDefaultState();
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
  }

  const StillOnCore = {
    APP_LABELS,
    STORAGE_KEY,
    STATE_VERSION,
    extractEvent,
    sha256Hex,
    computeFingerprint,
    normalizeTitle,
    serializeState,
    hydrateState,
    createDefaultState,
    loadPersistedState,
    savePersistedState,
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
    formatTimestamp,
  };

  if (typeof module !== "undefined" && module.exports) {
    module.exports = StillOnCore;
  }
  globalThis.StillOnCore = StillOnCore;
})();
