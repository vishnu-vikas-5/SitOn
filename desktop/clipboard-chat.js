(async function () {
  "use strict";
  const input = document.getElementById("cc-chat");
  const chipsEl = document.getElementById("cc-chips");
  const cancelBtn = document.getElementById("cc-cancel");

  cancelBtn.addEventListener("click", () => globalThis.StillOnDesktop?.closeClipboardChat());
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape") globalThis.StillOnDesktop?.closeClipboardChat();
  });

  const cfg = await globalThis.StillOnDesktop?.getClipboardConfig();
  if (cfg?.clipboardChatLabel) {
    input.value = cfg.clipboardChatLabel;
  } else if (cfg?.allowedChats?.length) {
    input.value = cfg.allowedChats[0];
  } else {
    input.value = "Clipboard";
  }

  for (const chat of cfg?.allowedChats || []) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "desktop-chip";
    btn.textContent = chat;
    btn.addEventListener("click", () => {
      input.value = chat;
    });
    chipsEl.append(btn);
  }

  document.getElementById("cc-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const label = input.value.trim();
    if (!label) return;
    await globalThis.StillOnDesktop?.saveClipboardChat({ chatLabel: label, enableWatcher: true });
  });
})();
