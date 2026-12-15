import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const desktopDir = path.resolve(__dirname, "..");
const webDir = path.resolve(desktopDir, "../web");

const requiredDesktop = [
  "package.json",
  "main.mjs",
  "preload.cjs",
  "desktop-extra.css",
  "quick-paste.html",
  "clipboard-chat.html",
  "fda-info.html",
  "assets/trayTemplate.png",
  "assets/trayTemplate@2x.png",
  "build/icon.png",
  "build/entitlements.mac.plist",
];

for (const rel of requiredDesktop) {
  const full = path.join(desktopDir, rel);
  if (!fs.existsSync(full)) {
    throw new Error(`Missing required desktop artifact: ${full}`);
  }
}

for (const rel of ["index.html", "styles.css", "still-on-core.js", "app.js"]) {
  const full = path.join(webDir, rel);
  if (!fs.existsSync(full)) {
    throw new Error(`Missing shared web artifact: ${full}`);
  }
}

// Verify zero external HTTP/HTTPS URLs inside desktop HTML/JS
const toScan = [
  "main.mjs",
  "preload.cjs",
  "quick-paste.html",
  "quick-paste.js",
  "clipboard-chat.html",
  "clipboard-chat.js",
  "fda-info.html",
  "fda-info.js",
];
for (const rel of toScan) {
  const txt = fs.readFileSync(path.join(desktopDir, rel), "utf8");
  if (/https?:\/\//i.test(txt)) {
    throw new Error(`Unexpected external URL in ${rel}`);
  }
}

console.log("desktop verify OK: all artifacts present, zero external URLs.");
