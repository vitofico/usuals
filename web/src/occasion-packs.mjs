import { isUnit } from "./units.mjs";
import { categories } from "./categories.mjs";
import { normalize } from "./identity.mjs";
import { decimal } from "./intents.mjs";
function canonicalGtin(value) {
  if (typeof value !== "string" || !/^(?:\d{8}|\d{12}|\d{13})$/.test(value)) return null;
  const code = value.padStart(13, "0");
  return /^0+$/.test(code) || [...code].reduce((sum, digit, index) => sum + Number(digit) * (index % 2 ? 3 : 1), 0) % 10 ? null : code;
}
export function validatePacks(packs) {
  if (!Array.isArray(packs)) throw new Error("invalid packs");
  const check = packCheck();
  packs.forEach(check);
  return packs;
}
/** Checks packs one after another. One that throws does not count for those after it. */
export function packCheck() {
  const ids = new Set();
  let total = 0;
  return pack => {
    if (ids.size === 100 || total + (pack?.items?.length ?? 0) > 2000) throw new Error("invalid packs");
    if (typeof pack?.id !== "string" || !pack.id.trim() || pack.id.length > 100 || ids.has(pack.id) ||
        typeof pack.name !== "string" || !pack.name.trim() || pack.name.length > 100 || !Array.isArray(pack.items) || pack.items.length > 200) throw new Error("invalid pack");
    const rows = new Set();
    for (const item of pack.items) {
      if (typeof item?.id !== "string" || !item.id.trim() || item.id.length > 100 || rows.has(item.id) ||
          typeof item.name !== "string" || !normalize(item.name) || item.name.length > 500 ||
          ((item.amount == null) !== (item.unit == null)) || item.amount != null && (typeof item.amount !== "number" || !Number.isFinite(item.amount) || item.amount < 0 || !isUnit(item.unit)) ||
          item.note != null && (typeof item.note !== "string" || item.note.length > 1000) ||
          item.store != null && (typeof item.store !== "string" || item.store.length > 80) ||
          item.category != null && !categories.includes(item.category) ||
          item.gtin != null && !canonicalGtin(item.gtin)) throw new Error("invalid pack item");
      rows.add(item.id);
    }
    ids.add(pack.id);
    total += pack.items.length;
  };
}
export function packFacts(item) {
  return { ...item, ...(item.gtin != null ? { gtin: canonicalGtin(item.gtin) } : {}), quantity: item.amount == null ? null : decimal(item.amount) };
}
export function packItem(facts, category = null) {
  return { id: crypto.randomUUID(), name: facts.name, amount: facts.quantity == null ? null : Number(facts.quantity),
    unit: facts.unit ?? null, note: facts.note ?? null, store: facts.store ?? null, gtin: facts.gtin ?? null, category };
}
// Android writes null defaults and orders fields differently. Item order still matters.
function samePack(saved, incoming) {
  function sameRecord(a, b) {
    return Object.keys({ ...a, ...b }).every(key => (a[key] ?? null) === (b[key] ?? null));
  }
  const { items, ...header } = saved, { items: other, ...otherHeader } = incoming;
  return sameRecord(header, otherHeader) && items.length === other.length &&
    items.every((row, i) => sameRecord(row, other[i]));
}
export function mergePacks(current, incoming) {
  validatePacks(current); validatePacks(incoming);
  const existing = new Map(current.map(pack => [pack.id, pack]));
  for (const pack of incoming) {
    if (!existing.has(pack.id)) existing.set(pack.id, pack);
    else if (!samePack(existing.get(pack.id), pack)) throw new Error("pack conflict");
  }
  return validatePacks([...existing.values()]);
}
export class PackVersionError extends Error {}
export function readPackArchive(text) {
  if (new TextEncoder().encode(text).length > 10 * 1024 * 1024) throw new Error("archive too large");
  const value = JSON.parse(text);
  if (Object.hasOwn(value, "occasionPacks")) {
    if (value.formatVersion !== 1) throw new PackVersionError();
    if (Object.keys(value).length !== 2) throw new Error("ambiguous pack archive");
    return validatePacks(value.occasionPacks);
  }
  if (![3, 4].includes(value.formatVersion)) throw new PackVersionError();
  return validatePacks(value.personalShopping?.packs);
}
