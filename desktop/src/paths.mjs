import path from "node:path";
import fs from "node:fs";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);

export function resolveWebDir() {
  const candidates = [];
  if (process.resourcesPath) {
    candidates.push(path.join(process.resourcesPath, "web"));
  }
  candidates.push(path.resolve(__dirname, "../../web"));
  for (const dir of candidates) {
    if (fs.existsSync(path.join(dir, "still-on-core.js"))) {
      return dir;
    }
  }
  throw new Error(`Could not locate shared web/ directory. Checked: ${candidates.join(", ")}`);
}

export function loadSharedCore(webDir = resolveWebDir()) {
  return require(path.join(webDir, "still-on-core.js"));
}
