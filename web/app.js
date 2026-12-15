// StillOn Web UI Controller (uses shared StillOnCore module)
(function () {
  "use strict";

  const Core = globalThis.StillOnCore;
  if (!Core) throw new Error("StillOnCore module must load before app.js");
  const {
    APP_LABELS,
    normalizeTitle,
    serializeState,
    hydrateState,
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
    importRealChatOnState,
    formatDateLabel,
    formatTimeLabel,
    formatSchedule,
    formatTimestamp,
  } = Core;

  // --- UI Controller (runs only on index.html where DOM elements exist) ---
  if (!document.getElementById("commitment-list")) {
    return;
  }

  const state = loadPersistedState();
  let suppressDesktopBroadcast = false;

  function persistEverywhere() {
    savePersistedState(state);
    if (globalThis.StillOnDesktop && !suppressDesktopBroadcast) {
      globalThis.StillOnDesktop.saveUiState(serializeState(state));
    }
  }

  function logAndPersist(message, outcome) {
    state.log.unshift({ chatTitle: message.chatTitle, text: message.text, label: outcome.label });
    const statusEl = document.getElementById("pipeline-status");
    if (statusEl) statusEl.textContent = `${message.chatTitle}: ${outcome.label}`;
    persistEverywhere();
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
    persistEverywhere();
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
        persistEverywhere();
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
        persistEverywhere();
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
      persistEverywhere();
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

  if (globalThis.StillOnDesktop) {
    const syncIncomingDesktopState = (incomingSerialized) => {
      if (!incomingSerialized) return;
      suppressDesktopBroadcast = true;
      Object.assign(state, hydrateState(incomingSerialized));
      render();
      const dlg = document.getElementById("detail-dialog");
      if (dlg?.open && currentDetailCommitmentId != null) {
        openDetailDialog(currentDetailCommitmentId, true);
      }
      suppressDesktopBroadcast = false;
    };
    globalThis.StillOnDesktop.getState().then(syncIncomingDesktopState);
    globalThis.StillOnDesktop.onStateUpdated(syncIncomingDesktopState);
  } else {
    window.addEventListener("storage", (e) => {
      if (e.key === Core.STORAGE_KEY && e.newValue) {
        try {
          Object.assign(state, hydrateState(JSON.parse(e.newValue)));
          render();
          const dlg = document.getElementById("detail-dialog");
          if (dlg?.open && currentDetailCommitmentId != null) {
            openDetailDialog(currentDetailCommitmentId, true);
          }
        } catch (_err) {
          // Ignore malformed storage event
        }
      }
    });
  }
})();
