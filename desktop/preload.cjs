const { contextBridge, ipcRenderer } = require("electron");

// Strict typed allowlist IPC bridge — zero raw ipcRenderer exposed, sandbox/contextIsolation safe.
contextBridge.exposeInMainWorld("StillOnDesktop", {
  getState: () => ipcRenderer.invoke("stillon:getState"),
  saveUiState: (serializedState) => ipcRenderer.invoke("stillon:saveUiState", serializedState),
  submitQuickPaste: (payload) => ipcRenderer.invoke("stillon:submitQuickPaste", payload),
  closeQuickPaste: () => ipcRenderer.invoke("stillon:closeQuickPaste"),
  getClipboardConfig: () => ipcRenderer.invoke("stillon:getClipboardConfig"),
  saveClipboardChat: (payload) => ipcRenderer.invoke("stillon:saveClipboardChat", payload),
  closeClipboardChat: () => ipcRenderer.invoke("stillon:closeClipboardChat"),
  runNotificationProbe: () => ipcRenderer.invoke("stillon:runNotificationProbe"),
  getExperimentalStatus: () => ipcRenderer.invoke("stillon:getExperimentalStatus"),
  toggleNotificationReader: (enabled) => ipcRenderer.invoke("stillon:toggleNotificationReader", Boolean(enabled)),
  setNotificationBundles: (bundles) => ipcRenderer.invoke("stillon:setNotificationBundles", bundles),
  openSystemSettingsFda: () => ipcRenderer.invoke("stillon:openSystemSettingsFda"),
  closeFdaWindow: () => ipcRenderer.invoke("stillon:closeFdaWindow"),
  onStateUpdated: (callback) => {
    if (typeof callback !== "function") return () => {};
    const handler = (_event, state) => callback(state);
    ipcRenderer.on("stillon:state-updated", handler);
    return () => ipcRenderer.removeListener("stillon:state-updated", handler);
  },
});
