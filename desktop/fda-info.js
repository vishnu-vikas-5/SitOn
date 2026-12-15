(async function () {
  "use strict";

  async function refreshProbe() {
    const res = await globalThis.StillOnDesktop?.runNotificationProbe();
    if (!res) return;
    document.getElementById("probe-macos").textContent = res.macOsVersion || "Unknown";
    document.getElementById("probe-path").textContent = res.dbPathFound || (res.candidatePathsChecked || []).join(", ");
    document.getElementById("probe-fda").textContent = res.fdaGranted ? "Granted" : "Not granted";
    document.getElementById("probe-text").textContent = res.whatsappTextPresent ? "Present" : "Not readable / missing";
    document.getElementById("probe-decode").textContent = res.decodingSupported ? "Working" : "Not available";

    const banner = document.getElementById("fda-status-banner");
    const stateEl = document.getElementById("probe-state");
    if (res.supported) {
      banner.classList.remove("is-alert");
      banner.textContent = "Step 3.0 probe passed, but automatic DB polling remains disabled in this release per safety policy.";
      stateEl.textContent = "Probe passed (Polling kept OFF)";
    } else {
      banner.classList.add("is-alert");
      banner.textContent = `Not available on this macOS version / settings: ${res.reason}`;
      stateEl.textContent = "Disabled — Not supported on current macOS settings";
    }
  }

  document.getElementById("fda-close").addEventListener("click", () => globalThis.StillOnDesktop?.closeFdaWindow());
  document.getElementById("fda-reprobe").addEventListener("click", refreshProbe);
  document.getElementById("fda-open-settings").addEventListener("click", () => globalThis.StillOnDesktop?.openSystemSettingsFda());
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape") globalThis.StillOnDesktop?.closeFdaWindow();
  });

  await refreshProbe();
})();
