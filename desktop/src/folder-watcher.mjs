import fs from "node:fs";
import path from "node:path";
import { importExportFileSync } from "./chat-importers.mjs";

const SUPPORTED_EXTENSIONS = new Set([".txt", ".zip", ".json"]);

export class FolderWatcher {
  constructor({ core, getState, getProcessedFiles, saveProcessedFile, onImported, onError }) {
    this.core = core;
    this.getState = getState;
    this.getProcessedFiles = getProcessedFiles;
    this.saveProcessedFile = saveProcessedFile;
    this.onImported = onImported || (() => {});
    this.onError = onError || (() => {});
    this._watcher = null;
    this._timer = null;
    this._folderPath = null;
    this._debounceTimer = null;
  }

  start(folderPath) {
    this.stop();
    if (!folderPath || !fs.existsSync(folderPath)) return;
    this._folderPath = folderPath;
    this.scanNow();

    try {
      this._watcher = fs.watch(folderPath, { persistent: false }, (_eventType, filename) => {
        if (filename && String(filename).startsWith(".")) return;
        clearTimeout(this._debounceTimer);
        this._debounceTimer = setTimeout(() => {
          this.scanNow();
        }, 350);
      });
    } catch (err) {
      this.onError(err);
    }

    // Periodic fallback scan catches atomic Finder/AirDrop moves where fs.watch misses an event
    this._timer = setInterval(() => {
      this.scanNow();
    }, 3000);
    this._timer.unref?.();
  }

  stop() {
    clearTimeout(this._debounceTimer);
    this._debounceTimer = null;
    if (this._timer) {
      clearInterval(this._timer);
      this._timer = null;
    }
    if (this._watcher) {
      this._watcher.close();
      this._watcher = null;
    }
    this._folderPath = null;
  }

  scanNow(folderOverride = null) {
    const dir = folderOverride || this._folderPath;
    if (!dir || !fs.existsSync(dir)) return [];

    let entries = [];
    try {
      entries = fs.readdirSync(dir, { withFileTypes: true });
    } catch (err) {
      this.onError(err);
      return [];
    }

    const processedMap = this.getProcessedFiles() || {};
    const results = [];

    for (const entry of entries) {
      if (!entry.isFile() || entry.name.startsWith(".")) continue;
      const ext = path.extname(entry.name).toLowerCase();
      if (!SUPPORTED_EXTENSIONS.has(ext)) continue;

      const fullPath = path.join(dir, entry.name);
      let stat;
      try {
        stat = fs.statSync(fullPath);
      } catch {
        continue;
      }
      const prev = processedMap[fullPath];
      if (prev && prev.size === stat.size && prev.mtimeMs === stat.mtimeMs) {
        continue;
      }

      try {
        const st = this.getState();
        const stats = importExportFileSync(fullPath, st, this.core, { autoAllowChat: true });
        this.saveProcessedFile(fullPath, { size: stat.size, mtimeMs: stat.mtimeMs });
        results.push({ fileName: entry.name, ...stats });
        this.onImported(entry.name, stats);
      } catch (err) {
        this.onError(err);
      }
    }
    return results;
  }
}
