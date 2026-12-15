(function () {
  "use strict";
  const form = document.getElementById("qp-form");
  const textEl = document.getElementById("qp-text");
  const resultEl = document.getElementById("qp-result");
  const closeBtn = document.getElementById("qp-close");

  closeBtn.addEventListener("click", () => globalThis.StillOnDesktop?.closeQuickPaste());
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape") globalThis.StillOnDesktop?.closeQuickPaste();
  });
  textEl.addEventListener("keydown", (e) => {
    if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
      e.preventDefault();
      form.requestSubmit();
    }
  });

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    const payload = {
      appPackage: document.getElementById("qp-app").value,
      chatTitle: document.getElementById("qp-chat").value.trim(),
      sender: document.getElementById("qp-sender").value.trim() || "Friend",
      text: textEl.value.trim(),
      timestampMs: Date.now(),
    };
    if (!payload.text) return;
    const outcome = await globalThis.StillOnDesktop?.submitQuickPaste(payload);
    resultEl.hidden = false;
    resultEl.classList.toggle("is-alert", outcome?.kind === "REVIEW");
    resultEl.textContent = outcome?.label || "Processed.";
    if (outcome && outcome.kind !== "IGNORED") {
      textEl.value = "";
      setTimeout(() => globalThis.StillOnDesktop?.closeQuickPaste(), 650);
    }
  });
})();
