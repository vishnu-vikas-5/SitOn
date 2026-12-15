import electron from "electron";
const {
  app,
  BrowserWindow,
  Menu,
  Tray,
  clipboard,
  dialog,
  globalShortcut,
  ipcMain,
  nativeImage,
  Notification,
  session,
  shell,
} = electron;
import path from "node:path";
import { fileURLToPath } from "node:url";
import { loadSharedCore, resolveWebDir } from "./src/paths.mjs";
import { DesktopStore } from "./src/desktop-store.mjs";
import { ClipboardWatcher, formatOutcomeNotification } from "./src/clipboard-watcher.mjs";
import { FolderWatcher } from "./src/folder-watcher.mjs";
import { runNotificationStoreProbe } from "./src/notification-probe.mjs";
import { NotificationReader } from "./src/notification-reader.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

// Strict Electron security hardening before ready
app.enableSandbox();

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
}

const webDir = resolveWebDir();
const core = loadSharedCore(webDir);
const preloadPath = path.join(__dirname, "preload.cjs");

let store;
let tray = null;
let mainWindow = null;
let quickPasteWindow = null;
let clipboardChatWindow = null;
let fdaWindow = null;
let clipboardWatcher = null;
let folderWatcher = null;
let notificationReader = null;
let isQuitting = false;
let shortcutConflictMessage = null;
let lastProbeSummary = null;
let notificationReaderError = null;

function notifyUser(title, body) {
  if (!title) return;
  try {
    if (Notification.isSupported()) {
      new Notification({ title, body: body || "" }).show();
    }
  } catch {
    // Non-fatal on headless/restricted environments
  }
}

function broadcastState() {
  const serialized = store.getSerializedState();
  for (const win of [mainWindow, quickPasteWindow]) {
    if (win && !win.isDestroyed()) {
      win.webContents.send("stillon:state-updated", serialized);
    }
  }
}

function buildWebPreferences() {
  return {
    preload: preloadPath,
    nodeIntegration: false,
    contextIsolation: true,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false,
    enableRemoteModule: false,
  };
}

function showMainWindow() {
  if (mainWindow && !mainWindow.isDestroyed()) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
    return;
  }

  mainWindow = new BrowserWindow({
    width: 1220,
    height: 840,
    minWidth: 760,
    minHeight: 600,
    title: "StillOn — Plan Change Detector",
    backgroundColor: "#B7DABB",
    show: false,
    webPreferences: buildWebPreferences(),
  });

  mainWindow.loadFile(path.join(webDir, "index.html"));
  mainWindow.once("ready-to-show", () => {
    mainWindow?.show();
    broadcastState();
  });
  mainWindow.on("close", (e) => {
    if (!isQuitting) {
      e.preventDefault();
      mainWindow.hide();
    }
  });
}

function openQuickPasteWindow() {
  if (quickPasteWindow && !quickPasteWindow.isDestroyed()) {
    quickPasteWindow.show();
    quickPasteWindow.focus();
    return;
  }
  quickPasteWindow = new BrowserWindow({
    width: 440,
    height: 490,
    resizable: false,
    title: "Quick Paste — StillOn",
    backgroundColor: "#B7DABB",
    alwaysOnTop: true,
    webPreferences: buildWebPreferences(),
  });
  quickPasteWindow.loadFile(path.join(__dirname, "quick-paste.html"));
  quickPasteWindow.on("closed", () => {
    quickPasteWindow = null;
  });
}

function openClipboardChatWindow() {
  if (clipboardChatWindow && !clipboardChatWindow.isDestroyed()) {
    clipboardChatWindow.show();
    clipboardChatWindow.focus();
    return;
  }
  clipboardChatWindow = new BrowserWindow({
    width: 430,
    height: 360,
    resizable: false,
    title: "Clipboard Chat Label — StillOn",
    backgroundColor: "#B7DABB",
    alwaysOnTop: true,
    webPreferences: buildWebPreferences(),
  });
  clipboardChatWindow.loadFile(path.join(__dirname, "clipboard-chat.html"));
  clipboardChatWindow.on("closed", () => {
    clipboardChatWindow = null;
  });
}

function openFdaProbeWindow() {
  if (fdaWindow && !fdaWindow.isDestroyed()) {
    fdaWindow.show();
    fdaWindow.focus();
    return;
  }
  fdaWindow = new BrowserWindow({
    width: 540,
    height: 540,
    resizable: true,
    title: "Experimental Notification Reader — StillOn",
    backgroundColor: "#B7DABB",
    webPreferences: buildWebPreferences(),
  });
  fdaWindow.loadFile(path.join(__dirname, "fda-info.html"));
  fdaWindow.on("closed", () => {
    fdaWindow = null;
  });
}

function ingestMessageThroughPipeline(message, { allowChatIfPrompted = false } = {}) {
  const cleanChat = String(message.chatTitle || "").trim();
  if (allowChatIfPrompted && cleanChat) {
    store.state.enabledApps.add(message.appPackage);
    if (!store.state.allowedChats.some((c) => c.toLowerCase() === cleanChat.toLowerCase())) {
      store.state.allowedChats.push(cleanChat);
    }
  }

  const outcome = core.processIncomingMessageOnState(store.state, message);
  if (outcome.kind !== "IGNORED" && outcome.kind !== "DUPLICATE") {
    store.state.log.unshift({
      chatTitle: cleanChat || "Unknown",
      text: message.text,
      label: outcome.label,
    });
    store.save();
    broadcastState();
    const note = formatOutcomeNotification(outcome, store.state, core);
    if (note) notifyUser(note.title, note.body);
  } else if (outcome.kind === "IGNORED") {
    // Only log explicitly submitted Quick Paste ignores if not silent background polling
    return outcome;
  }
  return outcome;
}

function registerGlobalShortcut(accelerator) {
  globalShortcut.unregisterAll();
  shortcutConflictMessage = null;
  const target = accelerator || "CommandOrControl+Shift+S";
  let ok = false;
  try {
    ok = globalShortcut.register(target, () => {
      openQuickPasteWindow();
    });
  } catch {
    ok = false;
  }
  if (!ok) {
    shortcutConflictMessage = `Shortcut ${target} is claimed by another app`;
    notifyUser("Shortcut Conflict", `${target} could not be registered; pick another in Tray → Shortcut.`);
  } else {
    store.config.shortcut = target;
    store.save();
  }
  refreshTrayMenu();
  return ok;
}

function enableClipboardWatcher(enable) {
  if (!enable) {
    clipboardWatcher.stop();
    store.config.clipboardWatcherEnabled = false;
    store.save();
    refreshTrayMenu();
    return;
  }
  if (!store.config.clipboardChatLabel) {
    // Ask which chat label to attach first; window enables watcher once saved
    openClipboardChatWindow();
    refreshTrayMenu();
    return;
  }
  store.state.enabledApps.add("com.stillon.clipboard");
  if (!store.state.allowedChats.some((c) => c.toLowerCase() === store.config.clipboardChatLabel.toLowerCase())) {
    store.state.allowedChats.push(store.config.clipboardChatLabel);
  }
  store.config.clipboardWatcherEnabled = true;
  store.save();
  clipboardWatcher.start({ seedCurrent: true });
  refreshTrayMenu();
}

async function chooseWatchedFolder() {
  const result = await dialog.showOpenDialog({
    title: "Select Folder for WhatsApp / Telegram Exports",
    properties: ["openDirectory", "createDirectory"],
  });
  if (result.canceled || !result.filePaths?.length) return;
  const chosen = result.filePaths[0];
  store.config.watchedFolder = chosen;
  store.save();
  folderWatcher.start(chosen);
  refreshTrayMenu();
  notifyUser("Watched Folder Active", `Watching ${path.basename(chosen)} for .txt, .zip & .json exports.`);
}

function clearWatchedFolder() {
  folderWatcher.stop();
  store.config.watchedFolder = null;
  store.save();
  refreshTrayMenu();
}

function refreshTrayMenu() {
  if (!tray) return;
  const watchLabel = store.config.watchedFolder
    ? path.basename(store.config.watchedFolder)
    : "None selected";
  const clipStatus = store.config.clipboardWatcherEnabled ? "ON" : "OFF";
  const clipChat = store.config.clipboardChatLabel || "Not set";
  const shortcutOptions = [
    "CommandOrControl+Shift+S",
    "CommandOrControl+Alt+S",
    "Control+Shift+S",
  ];

  const probeStatusLabel = notificationReaderError
    ? notificationReaderError
    : lastProbeSummary?.supported
      ? "Probe passed (Requires FDA • Experimental)"
      : "Not available on this macOS / settings";

  const readerEnabled = Boolean(store.config.experimentalNotificationReader && notificationReader?.enabled);
  const allowedBundles = store.config.notificationBundleAllowlist || ["net.whatsapp.WhatsApp"];
  const toggleBundle = (bundleId) => {
    const set = new Set(store.config.notificationBundleAllowlist || []);
    if (set.has(bundleId)) set.delete(bundleId);
    else set.add(bundleId);
    store.config.notificationBundleAllowlist = [...set];
    store.save();
    refreshTrayMenu();
  };

  const template = [
    { label: "Open StillOn", click: () => showMainWindow() },
    {
      label: `Quick Paste (${store.config.shortcut.replace("CommandOrControl", "Cmd")})`,
      click: () => openQuickPasteWindow(),
    },
    { type: "separator" },
    {
      label: `Clipboard Watcher: ${clipStatus}`,
      type: "checkbox",
      checked: store.config.clipboardWatcherEnabled,
      click: (item) => enableClipboardWatcher(item.checked),
    },
    {
      label: `Clipboard Chat: ${clipChat}`,
      click: () => openClipboardChatWindow(),
    },
    {
      label: `Watched Folder (${watchLabel})`,
      submenu: [
        { label: "Choose Folder…", click: () => chooseWatchedFolder() },
        {
          label: "Rescan Folder Now",
          enabled: Boolean(store.config.watchedFolder),
          click: () => folderWatcher.scanNow(),
        },
        {
          label: "Clear Folder",
          enabled: Boolean(store.config.watchedFolder),
          click: () => clearWatchedFolder(),
        },
      ],
    },
    {
      label: shortcutConflictMessage ? "Shortcut (Conflict)" : "Global Shortcut",
      submenu: shortcutOptions.map((acc) => ({
        label: acc.replace("CommandOrControl", "Cmd").replace("Alt", "Option"),
        type: "radio",
        checked: store.config.shortcut === acc,
        click: () => registerGlobalShortcut(acc),
      })),
    },
    {
      label: "Experimental",
      submenu: [
        { label: "Experimental. May stop working after a macOS update. Requires Full Disk Access.", enabled: false },
        {
          label: `Notification Reader: ${readerEnabled ? "ON" : "OFF"}`,
          type: "checkbox",
          checked: readerEnabled,
          enabled: Boolean(lastProbeSummary?.supported),
          click: (item) => setNotificationReaderEnabled(item.checked),
        },
        {
          label: "Notification App Allowlist",
          submenu: [
            {
              label: "WhatsApp (net.whatsapp.WhatsApp)",
              type: "checkbox",
              checked: allowedBundles.includes("net.whatsapp.WhatsApp"),
              click: () => toggleBundle("net.whatsapp.WhatsApp"),
            },
            {
              label: "Telegram (ru.keepcoder.Telegram)",
              type: "checkbox",
              checked: allowedBundles.includes("ru.keepcoder.Telegram"),
              click: () => toggleBundle("ru.keepcoder.Telegram"),
            },
            {
              label: "Slack (com.tinyspeck.slackmacgap)",
              type: "checkbox",
              checked: allowedBundles.includes("com.tinyspeck.slackmacgap"),
              click: () => toggleBundle("com.tinyspeck.slackmacgap"),
            },
          ],
        },
        { label: probeStatusLabel, enabled: false },
        { label: "View Step 3.0 Probe & FDA Guide…", click: () => openFdaProbeWindow() },
      ],
    },
    { type: "separator" },
    {
      label: "Quit StillOn",
      click: () => {
        isQuitting = true;
        app.quit();
      },
    },
  ];

  tray.setToolTip(`StillOn • Clipboard: ${clipStatus}`);
  tray.setContextMenu(Menu.buildFromTemplate(template));
}

function setupNetworkIsolationAndCsp() {
  // Hard Rule: Block EVERY outbound network request (only allow local file:// and devtools/data in CSP).
  session.defaultSession.webRequest.onBeforeRequest((details, callback) => {
    try {
      const parsed = new URL(details.url);
      if (parsed.protocol === "file:" || parsed.protocol === "data:") {
        callback({ cancel: false });
        return;
      }
    } catch {
      // Malformed URL -> block
    }
    callback({ cancel: true });
  });

  session.defaultSession.webRequest.onHeadersReceived((details, callback) => {
    callback({
      responseHeaders: {
        ...details.responseHeaders,
        "Content-Security-Policy": [
          "default-src 'self' data:; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data:; connect-src 'none'; object-src 'none';",
        ],
      },
    });
  });

  app.on("web-contents-created", (_event, contents) => {
    contents.setWindowOpenHandler(() => ({ action: "deny" }));
    contents.on("will-navigate", (navEvent, navUrl) => {
      if (!navUrl.startsWith("file://")) {
        navEvent.preventDefault();
      }
    });
  });
}

function registerTypedIpcHandlers() {
  ipcMain.handle("stillon:getState", () => store.getSerializedState());

  ipcMain.handle("stillon:saveUiState", (_event, serialized) => {
    if (!serialized || typeof serialized !== "object") return false;
    store.replaceStateFromUi(serialized);
    refreshTrayMenu();
    return true;
  });

  ipcMain.handle("stillon:submitQuickPaste", (_event, payload) => {
    if (!payload || typeof payload.text !== "string") {
      return { kind: "IGNORED", label: "Empty text" };
    }
    const cleanText = payload.text.trim();
    if (!cleanText) return { kind: "IGNORED", label: "Empty text" };
    const cleanChat = String(payload.chatTitle || "Quick Paste").trim() || "Quick Paste";
    const msg = {
      appPackage: String(payload.appPackage || "com.whatsapp"),
      chatTitle: cleanChat,
      sender: String(payload.sender || "Friend").trim() || "Friend",
      text: cleanText,
      timestampMs: Number(payload.timestampMs) || Date.now(),
    };
    // Explicit user submission from Quick Paste allows that chat cleanly
    const outcome = ingestMessageThroughPipeline(msg, { allowChatIfPrompted: true });
    if (outcome.kind === "IGNORED") {
      store.state.log.unshift({ chatTitle: cleanChat, text: cleanText, label: outcome.label });
      store.save();
      broadcastState();
    }
    return outcome;
  });

  ipcMain.handle("stillon:closeQuickPaste", () => {
    quickPasteWindow?.close();
  });

  ipcMain.handle("stillon:getClipboardConfig", () => ({
    clipboardChatLabel: store.config.clipboardChatLabel,
    allowedChats: store.state.allowedChats,
    enabled: store.config.clipboardWatcherEnabled,
  }));

  ipcMain.handle("stillon:saveClipboardChat", (_event, payload) => {
    const label = String(payload?.chatLabel || "").trim();
    if (!label) return false;
    store.config.clipboardChatLabel = label;
    store.state.enabledApps.add("com.stillon.clipboard");
    if (!store.state.allowedChats.some((c) => c.toLowerCase() === label.toLowerCase())) {
      store.state.allowedChats.push(label);
    }
    if (payload?.enableWatcher) {
      store.config.clipboardWatcherEnabled = true;
      clipboardWatcher.start({ seedCurrent: true });
    }
    store.save();
    broadcastState();
    refreshTrayMenu();
    clipboardChatWindow?.close();
    return true;
  });

  ipcMain.handle("stillon:closeClipboardChat", () => {
    clipboardChatWindow?.close();
    refreshTrayMenu();
  });

  ipcMain.handle("stillon:runNotificationProbe", () => {
    lastProbeSummary = runNotificationStoreProbe();
    refreshTrayMenu();
    return lastProbeSummary;
  });

  ipcMain.handle("stillon:getExperimentalStatus", () => ({
    enabled: Boolean(store.config.experimentalNotificationReader && notificationReader?.enabled),
    allowedBundles: store.config.notificationBundleAllowlist || ["net.whatsapp.WhatsApp"],
    error: notificationReaderError,
    probe: lastProbeSummary,
  }));

  ipcMain.handle("stillon:toggleNotificationReader", (_event, enabled) => {
    return setNotificationReaderEnabled(Boolean(enabled));
  });

  ipcMain.handle("stillon:setNotificationBundles", (_event, bundles) => {
    if (!Array.isArray(bundles)) return false;
    store.config.notificationBundleAllowlist = bundles.map((b) => String(b).trim()).filter(Boolean);
    store.save();
    refreshTrayMenu();
    return true;
  });

  ipcMain.handle("stillon:openSystemSettingsFda", async () => {
    await shell.openExternal("x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles");
  });

  ipcMain.handle("stillon:closeFdaWindow", () => {
    fdaWindow?.close();
  });
}

function setNotificationReaderEnabled(enable) {
  if (!enable) {
    notificationReader?.stop();
    store.config.experimentalNotificationReader = false;
    store.save();
    refreshTrayMenu();
    return false;
  }
  lastProbeSummary = runNotificationStoreProbe();
  if (!lastProbeSummary?.supported) {
    notificationReader?.stop();
    store.config.experimentalNotificationReader = false;
    store.save();
    refreshTrayMenu();
    openFdaProbeWindow();
    return false;
  }
  notificationReaderError = null;
  store.config.experimentalNotificationReader = true;
  store.save();
  notificationReader.start();
  notificationReader.pollOnce();
  refreshTrayMenu();
  return true;
}

app.on("second-instance", () => {
  showMainWindow();
});

app.on("before-quit", () => {
  isQuitting = true;
  clipboardWatcher?.stop();
  folderWatcher?.stop();
  notificationReader?.stop();
  globalShortcut.unregisterAll();
});

app.on("window-all-closed", () => {
  // Stay running in the macOS menu bar unless user clicks Quit
  if (process.platform !== "darwin" && isQuitting) {
    app.quit();
  }
});

app.whenReady().then(() => {
  setupNetworkIsolationAndCsp();

  store = new DesktopStore(path.join(app.getPath("userData"), "stillon-desktop.json"), core);

  clipboardWatcher = new ClipboardWatcher({
    core,
    readClipboardText: () => clipboard.readText(),
    getChatLabel: () => store.config.clipboardChatLabel || "Clipboard",
    onScheduleAccepted: (candidateMessage) => {
      ingestMessageThroughPipeline(candidateMessage, { allowChatIfPrompted: false });
    },
  });

  folderWatcher = new FolderWatcher({
    core,
    getState: () => store.state,
    getProcessedFiles: () => store.config.processedFiles,
    saveProcessedFile: (filePath, meta) => {
      store.config.processedFiles[filePath] = meta;
      store.save();
    },
    onImported: (fileName, stats) => {
      if (stats.created > 0 || stats.updated > 0 || stats.reviews > 0) {
        store.state.log.unshift({
          chatTitle: stats.chatTitle,
          text: `Watched folder (${fileName}): ${stats.total} lines`,
          label: `${stats.created} created, ${stats.updated} updated, ${stats.reviews} review`,
        });
        store.save();
        broadcastState();
        notifyUser(
          `Imported ${stats.chatTitle}`,
          `${stats.created} new • ${stats.updated} updated • ${stats.reviews} review`
        );
      }
    },
  });

  lastProbeSummary = runNotificationStoreProbe();

  notificationReader = new NotificationReader({
    core,
    getDbPath: () => lastProbeSummary?.dbPathFound || null,
    getAllowedBundles: () => store.config.notificationBundleAllowlist || ["net.whatsapp.WhatsApp"],
    getLastSeenAppleDate: () => store.config.lastNotificationAppleDate || 0,
    setLastSeenAppleDate: (val) => {
      store.config.lastNotificationAppleDate = val;
      store.save();
    },
    onScheduleAccepted: (msg) => {
      // Only schedules passing extraction & allowlist reach here (non-schedule text already discarded)
      ingestMessageThroughPipeline(msg, { allowChatIfPrompted: false });
    },
    onUnsupportedFailure: (errText) => {
      notificationReaderError = errText || "Notification reader stopped: unsupported format";
      store.config.experimentalNotificationReader = false;
      store.save();
      refreshTrayMenu();
      notifyUser("Experimental Notification Reader Stopped", notificationReaderError);
    },
  });

  const trayIconPath = path.join(__dirname, "assets", "trayTemplate.png");
  const trayIcon = nativeImage.createFromPath(trayIconPath);
  trayIcon.setTemplateImage(true);
  tray = new Tray(trayIcon);

  registerTypedIpcHandlers();
  registerGlobalShortcut(store.config.shortcut);
  refreshTrayMenu();

  if (store.config.watchedFolder) {
    folderWatcher.start(store.config.watchedFolder);
  }

  // Keep dock/window convenient on initial launch while tray remains active on close
  showMainWindow();

  if (process.argv.includes("--smoke")) {
    mainWindow.webContents.once("did-finish-load", async () => {
      try {
        await new Promise((r) => setTimeout(r, 400));
        const smoke = await mainWindow.webContents.executeJavaScript(`
          (async () => {
            let fetchBlocked = false;
            try {
              const probeUrl = ["https", "://example.invalid/blocked"].join("");
              await fetch(probeUrl);
            } catch (_e) {
              fetchBlocked = true;
            }
            const probe = await window.StillOnDesktop.runNotificationProbe();
            const out1 = await window.StillOnDesktop.submitQuickPaste({
              appPackage: "com.whatsapp",
              chatTitle: "CSE Final Year",
              sender: "Dr. Priya",
              text: "Review on Friday 10 AM",
              timestampMs: Date.parse("2026-12-14T09:00:00+05:30")
            });
            const out2 = await window.StillOnDesktop.submitQuickPaste({
              appPackage: "com.whatsapp",
              chatTitle: "CSE Final Year",
              sender: "Karthik",
              text: "Review shifted to Monday",
              timestampMs: Date.parse("2026-12-14T09:15:00+05:30")
            });
            await new Promise((r) => setTimeout(r, 150));
            const st = await window.StillOnDesktop.getState();
            return {
              hasBridge: Boolean(window.StillOnDesktop),
              hasProcess: typeof window.process !== "undefined",
              hasRequire: typeof window.require !== "undefined",
              fetchBlocked,
              domCards: document.querySelectorAll("#commitment-list .commitment-card").length,
              out1Kind: out1?.kind,
              out2Kind: out2?.kind,
              commitments: st?.commitments?.length || 0,
              probeSupported: probe?.supported,
              probeMacOs: probe?.macOsVersion,
              probeFda: probe?.fdaGranted,
            };
          })()
        `);
        console.log("ELECTRON_SMOKE_RESULT:", JSON.stringify(smoke));
      } catch (err) {
        console.error("ELECTRON_SMOKE_ERROR:", err);
        process.exitCode = 1;
      } finally {
        isQuitting = true;
        app.quit();
      }
    });
  }

  app.on("activate", () => {
    showMainWindow();
  });
});
