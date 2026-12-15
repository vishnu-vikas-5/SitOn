(async function () {
  "use strict";

  const toggleEl = document.getElementById("exp-reader-toggle");
  const hintEl = document.getElementById("exp-toggle-hint");

  async function refreshProbe() {
    const res = await globalThis.StillOnDesktop?.runNotificationProbe();
    const status = await globalThis.StillOnDesktop?.getExperimentalStatus();
    if (!res) return;
    document.getElementById("probe-macos").textContent = res.macOsVersion || "Unknown";
    document.getElementById("probe-path").textContent = res.dbPathFound || (res.candidatePathsChecked || []).join(", ");
    document.getElementById("probe-fda").textContent = res.fdaGranted ? "Granted" : "Not granted";
    document.getElementById("probe-text").textContent = res.whatsappTextPresent ? "Present" : "Not readable / missing";
    document.getElementById("probe-decode").textContent = res.decodingSupported ? "Working" : "Not available";

    const banner = document.getElementById("fda-status-banner");
    const stateEl = document.getElementById("probe-state");

    for (const cb of document.querySelectorAll(".exp-bundle-cb")) {
      cb.checked = (status?.allowedBundles || []).includes(cb.value);
    }

    toggleEl.disabled = !res.supported;
    toggleEl.checked = Boolean(res.supported && status?.enabled);

    if (status?.error) {
      banner.classList.add("is-alert");
      banner.textContent = status.error;
      stateEl.textContent = "Disabled — Unsupported format";
    } else if (res.supported) {
      banner.classList.remove("is-alert");
      banner.textContent = "Step 3.0 probe passed! You may optionally toggle the Experimental Notification Reader on below.";
      stateEl.textContent = status?.enabled ? "Active (Experimental)" : "Ready (Off by default)";
      hintEl.textContent = "Experimental. May stop working after a macOS update. Reads allowlisted notifications read-only.";
    } else {
      banner.classList.add("is-alert");
      banner.textContent = `Not available on this macOS version / settings: ${res.reason}`;
      stateEl.textContent = "Disabled — Not supported on current macOS settings";
      hintEl.textContent = "Toggle locked OFF until Full Disk Access & notification preview text pass the read-only probe.";
    }
  }

  toggleEl.addEventListener("change", async () => {
    await globalThis.StillOnDesktop?.toggleNotificationReader(toggleEl.checked);
    await refreshProbe();
  });

  for (const cb of document.querySelectorAll(".exp-bundle-cb")) {
    cb.addEventListener("change", async () => {
      const selected = [...document.querySelectorAll(".exp-bundle-cb")]
        .filter((x) => x.checked)
        .map((x) => x.value);
      await globalThis.StillOnDesktop?.setNotificationBundles(selected);
    });
  }

  document.getElementById("fda-close").addEventListener("click", () => globalThis.StillOnDesktop?.closeFdaWindow());
  document.getElementById("fda-reprobe").addEventListener("click", refreshProbe);
  document.getElementById("fda-open-settings").addEventListener("click", () => globalThis.StillOnDesktop?.openSystemSettingsFda());
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape") globalThis.StillOnDesktop?.closeFdaWindow();
  });

  await refreshProbe();
})();
