import { historyTrips } from "./shopping.mjs";
import { categories } from "./categories.mjs";

export function aisleOrder(saved, shop) {
  const order = saved?.find(([name]) => name === shop)?.[1] ?? [];
  return [...new Set([...order.filter(id => categories.includes(id)), ...categories])];
}

export function purchaseTable(projection) {
  const data = [["shop_utc", "picked_utc", "name", "quantity", "unit", "store"]];
  const iso = timestamp => new Date(timestamp).toISOString();
  for (const trip of historyTrips(projection))
    for (const item of trip.items)
      data.push([iso(trip.closedAt), iso(item.boughtAt), item.name, item.quantity, item.unit, item.store]);
  const quote = value => {
    const text = String(value ?? "");
    const literal = /^\s*[=+@-]/.test(text) ? "'" + text : text;
    return '"' + literal.replaceAll('"', '""') + '"';
  };
  return data.map(row => row.map(quote).join(",")).join("\r\n") + "\r\n";
}

/** Excel reads a CSV file without a byte order mark in the system code page, which garbles accents. */
export const purchaseFile = projection => new Blob(["\uFEFF", purchaseTable(projection)], { type: "text/csv;charset=utf-8" });

export function purchaseFileName(name, now = new Date()) {
  const date = [now.getFullYear(), now.getMonth() + 1, now.getDate()].map(part => String(part).padStart(2, "0")).join("-");
  const safe = [...name.replace(/[\\/:*?"<>|\p{Cc}]+/gu, " ").trim().replace(/^\.+/, "")].slice(0, 80).join("").trim();
  return `${safe || "usuals"} ${date}.csv`;
}

export function downloadPurchases(projection, name) {
  const url = URL.createObjectURL(purchaseFile(projection));
  const link = document.createElement("a");
  link.download = purchaseFileName(name);
  link.href = url;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
}

export class ShoppingBaseline {
  constructor(rows) { this.seen = new Set(rows.map(row => row.id)); }
  additions(visibleNeeded) { return visibleNeeded.filter(row => !this.seen.has(row.id)); }
  mark(row) { this.seen.add(row.id); }
}

const sessionKey = "usuals-shopping-session";
/**
 * Shopping mode, its baseline and the store filter of each list. Phone browsers discard a page in the background, so
 * session storage keeps them for this tab until the mode ends or the account signs out.
 */
export class ShoppingSession {
  #baselines = new Map();
  #stores = new Map();
  constructor(storage, userId) {
    Object.assign(this, { storage, userId });
    try {
      const saved = JSON.parse(storage.getItem(sessionKey));
      if (saved.userId !== userId) return;
      for (const [id, { seen, store }] of Object.entries(saved.lists)) {
        if (Array.isArray(seen)) this.#baselines.set(id, new ShoppingBaseline(seen.map(row => ({ id: row }))));
        if (typeof store === "string") this.#stores.set(id, store);
      }
    } catch { /* Nothing readable was kept. */ }
  }
  baseline(id) { return this.#baselines.get(id); }
  store(id) { return this.#stores.get(id) ?? null; }
  start(id, rows) { this.#baselines.set(id, new ShoppingBaseline(rows)); this.#save(); }
  stop(id) { this.#baselines.delete(id); this.#save(); }
  filter(id, store) {
    if (store) this.#stores.set(id, store); else this.#stores.delete(id);
    this.#save();
  }
  mark(id, rows) {
    const baseline = this.#baselines.get(id), added = baseline?.additions(rows);
    if (!added?.length) return;
    added.forEach(row => baseline.mark(row));
    this.#save();
  }
  static forget(storage) { try { storage.removeItem(sessionKey); } catch { /* Nothing can have been kept. */ } }
  #save() {
    const ids = new Set([...this.#baselines.keys(), ...this.#stores.keys()]);
    if (!ids.size) return ShoppingSession.forget(this.storage);
    const lists = Object.fromEntries([...ids].map(id => [id,
      { seen: this.#baselines.has(id) ? [...this.#baselines.get(id).seen] : undefined, store: this.#stores.get(id) }]));
    try { this.storage.setItem(sessionKey, JSON.stringify({ userId: this.userId, lists })); }
    catch { /* The mode still works until the page is reloaded. */ }
  }
}
