const defaultPalette = "aubergine";
export const palettes = Object.freeze([defaultPalette, "grove", "tide", "aegean"]);
const key = "usuals-palette";
export const paletteId = (id) => id == null ? defaultPalette : (palettes.includes(id) ? id : "plum");

export function readPalette(storage) {
  try { return paletteId(storage.getItem(key)); } catch { return defaultPalette; }
}

export function writePalette(id, storage) {
  const selected = paletteId(id);
  try { storage.setItem(key, selected); } catch { /* The live choice still works without storage. */ }
  return selected;
}

export const backgroundStyles = Object.freeze(["plain", "artwork", "cut-letter"]);
const compactModeKey = "usuals-compact-mode";
const backgroundKey = "usuals-background-style";
export const backgroundStyleId = (id) => backgroundStyles.includes(id) ? id : "artwork";

export function readBackgroundStyle(storage) {
  try { return backgroundStyleId(storage.getItem(backgroundKey)); } catch { return "artwork"; }
}

export function readCompactMode(storage) {
  try { return storage.getItem(compactModeKey) === "true"; } catch { return false; }
}

export function writeCompactMode(enabled, storage) {
  try { storage.setItem(compactModeKey, String(enabled)); } catch { /* The live choice still works without storage. */ }
}

export function writeBackgroundStyle(id, storage) {
  const selected = backgroundStyleId(id);
  try { storage.setItem(backgroundKey, selected); } catch { /* Keep the live choice when storage is unavailable. */ }
  return selected;
}
