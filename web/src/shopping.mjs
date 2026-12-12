import { isUnit } from "./units.mjs";
import { validatePacks } from "./occasion-packs.mjs";
import { canonical, rows, captures, isChecked } from "./intents.mjs";
import { normalize } from "./identity.mjs";

export const DAY = 86400000;
const compare = (a, b) => a < b ? -1 : a > b ? 1 : 0;
export function itemKey(item, aliases = {}) {
  const barcode = item.gtin && `gtin:${item.gtin}`;
  return canonical(barcode && (item.name === item.gtin || Object.hasOwn(aliases, barcode))
    ? barcode : item.key ?? normalize(item.name), aliases);
}
export function purchases(p) {
  return Object.entries(p.purchases ?? {}).map(([id, value]) => ({ ...value, id }));
}
export function historyTrips(p, query = "") {
  const needle = normalize(query);
  const grouped = new Map();
  for (const purchase of purchases(p)) {
    if (needle && !normalize(purchase.name).includes(needle)) continue;
    const group = grouped.get(purchase.tripId) ?? [];
    group.push(purchase);
    grouped.set(purchase.tripId, group);
  }
  return [...grouped].map(([id, items]) => ({ id,
    closedAt: p.trips?.[id]?.closedAt ?? Math.max(...items.map((item) => item.boughtAt)),
    items: items.sort((a, b) => compare(a.name, b.name) || compare(a.id, b.id)),
  })).sort((a, b) => b.closedAt - a.closedAt || compare(a.id, b.id));
}
function vote({ unit, quantity }) {
  const value = Number(quantity);
  if (!isUnit(unit) || !Number.isFinite(value) || value <= 0) return null;
  if (unit === "KILOGRAM") return "GRAM:" + value * 1000;
  if (unit === "LITRE") return "MILLILITRE:" + value * 1000;
  return unit + ":" + value;
}

// Match QuantityHints. One vote per trip and at most five trips, including ambiguous ones.
function rememberedAmount(items) {
  const trips = new Map(), amounts = new Map();
  for (const row of items) {
    if (!trips.has(row.tripId) && trips.size < 5) trips.set(row.tripId, []);
    trips.get(row.tripId)?.push(row);
  }
  for (const group of trips.values()) {
    const { quantity, unit } = group[0], id = vote(group[0]);
    if (id && group.every(row => vote(row) === id)) {
      if (!amounts.has(id)) amounts.set(id, { quantity, unit, count: 0 });
      amounts.get(id).count++;
    }
  }
  const [best, second] = [...amounts.values()].sort((a, b) => b.count - a.count);
  if (!best || best.count < 2 || best.count === second?.count) return null;
  return { quantity: best.quantity, unit: best.unit };
}

/** Same factual eligibility and ordering as smart/ReviewRanker.kt. No inferred intervals. */
export function reviewCandidates(p, now, muted = []) {
  const trips = Object.entries(p.trips ?? {}).map(([id, trip]) => ({ ...trip, id }))
    .filter((trip) => trip.closedAt <= now)
    .sort((a, b) => b.closedAt - a.closedAt || compare(a.id, b.id)).slice(0, 8);
  if (!trips.length) return [];
  const weights = new Map(trips.map((trip, index) => [trip.id, trips.length - index]));
  const ids = new Set(trips.map((trip) => trip.id)), aliases = p.aliases ?? {};
  const excluded = new Set([...rows(p).map((row) => itemKey(row.facts, aliases)), ...muted.map((key) => canonical(key, aliases))]);
  const preferences = new Map();
  // Prefer a canonical preference over an alias, just like ItemIdentity.preferences.
  for (const key of Object.keys(p.preferences ?? {}).sort((a, b) =>
    Number(a !== canonical(a, aliases)) - Number(b !== canonical(b, aliases)) || compare(a, b))) {
    const resolved = canonical(key, aliases);
    if (!preferences.has(resolved)) preferences.set(resolved, p.preferences[key]);
  }
  const groups = new Map();
  for (const purchase of purchases(p).filter((item) => ids.has(item.tripId) && item.boughtAt <= now)) {
    const key = itemKey(purchase, aliases), group = groups.get(key) ?? [];
    group.push(purchase); groups.set(key, group);
  }
  return [...groups].flatMap(([key, items]) => {
    const preference = preferences.get(key), shopCount = new Set(items.map((item) => item.tripId)).size;
    if (!key.trim() || excluded.has(key) || preference?.muted || preference?.repeatEveryDays != null ||
        (preference?.snoozedUntil != null && trips[0].closedAt <= preference.snoozedUntil) ||
        (shopCount < 2 && (trips.length >= 3 || !items.some((item) => item.tripId === trips[0].id)))) return [];
    const latest = items.sort((a, b) => b.boughtAt - a.boughtAt || compare(a.id, b.id))[0];
    const recentShopScore = [...new Set(items.map(item => item.tripId))].reduce((score, id) => score + weights.get(id), 0);
    return latest.boughtAt > now - DAY ? [] : [{ ...latest, key, shopCount, windowSize: trips.length, recentShopScore, hint: rememberedAmount(items) }];
  }).sort((a, b) => b.shopCount - a.shopCount || b.recentShopScore - a.recentShopScore || a.boughtAt - b.boughtAt || compare(a.key, b.key));
}
/** Reusing history/favourites leaves existing unchecked quantities alone, including aliases. */
export function addAgain(p, items, now, includeChecked = false) {
  const aliases = p.aliases ?? {}, present = new Set(rows(p).filter(row => includeChecked || !isChecked(row)).map((row) => itemKey(row.facts, aliases)));
  const fresh = items.filter((item) => {
    const key = itemKey(item, aliases);
    if (present.has(key)) return false;
    present.add(key); return true;
  });
  return captures(p, fresh.map((item) => ({ ...item, key: itemKey(item, aliases) })), now).map((payload, index) => ({
    ...payload, store: fresh[index].store ?? null, gtin: fresh[index].gtin ?? null,
  }));
}
/** A replay Undo may only remove the exact row this session created. */
export function unchangedRow(p, saved) {
  const row = rows(p).find((item) => item.id === saved?.id);
  return row && row.lifecycle === saved.lifecycle &&
    JSON.stringify(row.revisions) === JSON.stringify(saved.revisions) &&
    JSON.stringify(row.facts) === JSON.stringify(saved.facts) ? row : null;
}
export function rowRevisions(row) {
  const expected = Object.fromEntries(["name", "rawText", "quantity", "check", "note", "store", "position"]
    .map((field) => [field, row.revisions[field] ?? null]));
  return { ...expected, ...row.revisions, lifecycle: row.lifecycle ?? null };
}
export function guardedRemoval(row, now) {
  return { target: row.id, expected: rowRevisions(row), deletedAt: now, updatedAt: now };
}

/** Personal device choices, scoped to this account and list. Never a replica or auth store. */
export class ShoppingChoices {
  constructor(storage, scope) { this.storage = storage; this.key = `usuals-shopping-v1:${scope}`; }
  read() {
    let value = {}, damaged = false;
    try { value = JSON.parse(this.storage?.getItem(this.key) ?? "null") ?? {}; }
    catch { damaged = true; }
    const favorites = Array.isArray(value.favorites) ? value.favorites.filter(item =>
      typeof item?.name === "string" && item.name.trim() && item.name.length <= 1000 &&
      (item.quantity == null || typeof item.quantity === "string" && Number.isFinite(Number(item.quantity)) && Number(item.quantity) >= 0) &&
      (item.quantity == null || isUnit(item.unit))).slice(0, 500) : [];
    const muted = Array.isArray(value.muted) ? value.muted.filter(key => typeof key === "string").slice(0, 500) : [];
    const routes = Array.isArray(value.routes) ? value.routes.filter(route => Array.isArray(route) &&
      typeof route[0] === "string" && Array.isArray(route[1]) && route[1].every(id => typeof id === "string")) : [];
    const pauses = Array.isArray(value.pauses) ? value.pauses.filter(entry => typeof entry?.key === "string" &&
      Number.isSafeInteger(entry.until)) : [];
    damaged ||= value.routes != null && routes.length !== value.routes.length ||
      value.pauses != null && pauses.length !== value.pauses.length;
    const packs = [];
    if (value.packs != null) {
      if (!Array.isArray(value.packs)) damaged = true;
      else for (const pack of value.packs) {
        try { validatePacks([...packs, pack]); packs.push(pack); } catch { damaged = true; }
      }
    }
    damaged ||= value.favorites != null && (!Array.isArray(value.favorites) || favorites.length !== value.favorites.length) ||
      value.muted != null && (!Array.isArray(value.muted) || muted.length !== value.muted.length);
    return { favorites, muted, ...(routes.length ? { routes } : {}), ...(pauses.length ? { pauses } : {}), ...(value.packs != null ? { packs } : {}), ...(damaged ? { damaged: true } : {}) };
  }
  paused(now) { return (this.read().pauses ?? []).filter(entry => entry.until > now).map(entry => entry.key); }
  recover() {
    const value = this.read();
    try {
      if (!this.storage) throw new Error();
      const original = this.storage.getItem(this.key);
      if (original != null) this.storage.setItem(`${this.key}:recovery`, original);
      delete value.damaged;
      this.storage.setItem(this.key, JSON.stringify(value));
    } catch { throw Object.assign(new Error(), { code: "shoppingStorageUnavailable" }); }
    return value;
  }
  write(update) {
    const saved = this.read();
    if (saved.damaged) throw Object.assign(new Error(), { code: "shoppingRecoveryRequired" });
    const value = update(saved);
    if (value.packs) validatePacks(value.packs);
    try {
      if (!this.storage) throw new Error();
      this.storage.setItem(this.key, JSON.stringify(value));
    } catch { throw Object.assign(new Error(), { code: "shoppingStorageUnavailable" }); }
    return value;
  }
}

/** Includes lists no longer visible to this account and any manually recovered copies. */
export function localShoppingRecords(storage, userId, forget = false) {
  try {
    if (!storage || !userId) throw new Error();
    const prefix = "usuals-shopping-v1:" + userId + ":";
    const keys = Array.from({ length: storage.length }, (_, i) => storage.key(i)).filter(key => key?.startsWith(prefix));
    const copies = keys.filter(key => key.endsWith(":recovery")).length;
    if (forget) {
      for (const key of keys) storage.removeItem(key);
      if (keys.some(key => storage.getItem(key) !== null)) throw new Error();
    }
    return { lists: keys.length - copies, copies };
  } catch { throw Object.assign(new Error(), { code: "shoppingStorageUnavailable" }); }
}
