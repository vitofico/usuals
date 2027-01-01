import { hash, utf8 } from "./wire.mjs";

const DAY = 24 * 60 * 60 * 1000;
const defaults = () => ({ enabled: false, itemsAdded: true, shopsFinished: true, since: 0 });
const valid = (value) => value && ["enabled", "itemsAdded", "shopsFinished"].every((key) => typeof value[key] === "boolean")
  && Number.isSafeInteger(value.since) && value.since >= 0;

/** Personal choices for this account in this browser. Failed reads never opt someone in. */
export class NotificationChoices {
  constructor(storage, account, clock = Date.now) {
    Object.assign(this, { storage, clock });
    this.key = `usuals-notifications-v1:${account}`;
  }
  read() {
    try {
      const value = JSON.parse(this.storage?.getItem(this.key) ?? "null");
      return valid(value) ? value : defaults();
    } catch { return defaults(); }
  }
  configure(update) {
    const previous = this.read();
    const value = { ...previous, ...update, since: this.clock() };
    for (const key of ["itemsAdded", "shopsFinished"]) {
      const field = key + "Since";
      value[field] = previous.enabled && value.enabled && previous[key] && value[key]
        ? previous[field] ?? previous.since : value.since;
    }
    if (!valid(value)) throw new TypeError("invalid notification choices");
    try {
      if (!this.storage) throw new Error();
      this.storage.setItem(this.key, JSON.stringify(value));
    } catch { throw Object.assign(new Error(), { code: "notificationStorageUnavailable" }); }
    return value;
  }
}

/** Consumes every snapshot, including muted activity, so enabling never replays a backlog. */
export class BrowserActivity {
  #seen = new Map();
  #resetting = false;
  constructor(choices, clock = Date.now) { Object.assign(this, { choices, clock }); }
  consume(page, { lists, live = false, selected = null, visible = true } = {}) {
    if (page.reset) { this.#seen.clear(); this.#resetting = true; }
    for (const entry of page.removed) this.#seen.delete(entry.id);
    const settings = this.choices.read(), now = this.clock(), result = { items: 0, shops: 0 };
    for (const list of page.lists) {
      if (lists.get(list.id)?.seq !== list.seq) continue;
      const before = this.#seen.get(list.id);
      if (before && before.seq >= list.seq) continue;
      const events = Array.isArray(list.activity) ? list.activity.slice(-64) : [];
      this.#seen.set(list.id, { seq: list.seq, ids: new Set(events.map((event) => event.id)) });
      if (!before || this.#resetting || !live || !visible || !settings.enabled || list.id === selected || list.archived || list.members.length < 2) continue;
      const ids = [];
      for (const event of events) {
        if (typeof event.id !== "string" || before.ids.has(event.id) || !Number.isSafeInteger(event.at)
          || event.at <= ((event.kind === "items_added" ? settings.itemsAddedSince : settings.shopsFinishedSince) ?? settings.since) || event.at < now - DAY || event.at > now + 5 * 60 * 1000
          || !Number.isSafeInteger(event.count) || event.count <= 0) continue;
        if (event.kind === "items_added" && settings.itemsAdded) {
          result.items += event.count;
          ids.push(event.id);
        }
        if (event.kind === "shop_finished" && settings.shopsFinished) result.shops++;
      }
      if (ids.length && list.projection?.seen) (result.additions ??= []).push({ ids, seen: list.projection.seen });
    }
    for (const entry of page.removed) if (!lists.has(entry.id)) this.#seen.delete(entry.id);
    if (!page.hasMore) this.#resetting = false;
    return result;
  }
}

// Match only the server's fresh additions, within their own list. Try the newest
// intents first in small batches so a normal update needs just a few digests.
async function addedNames({ ids, seen }) {
  const pending = new Set(ids), found = new Map();
  const candidates = Object.values(seen).filter((intent) =>
    ["capture", "reuse", "pack"].includes(intent?.kind) && typeof intent.id === "string");
  while (pending.size && candidates.length) {
    const batch = candidates.splice(-32);
    const hashes = await Promise.all(batch.map((intent) => hash(utf8.encode(intent.id))));
    hashes.forEach((id, index) => {
      const name = batch[index].payload?.name;
      if (!pending.delete(id) || typeof name !== "string") return;
      const text = [...name.replace(/[\s\p{Cc}\u202a-\u202e\u2066-\u2069]+/gu, " ").trim()];
      if (text.length) found.set(id, text.length > 48 ? text.slice(0, 48).join("") + "…" : text.join(""));
    });
  }
  return ids.map((id) => found.get(id)).filter(Boolean);
}

export async function activityText(summary, t) {
  const messages = [];
  if (summary.items) {
    const names = [];
    for (const group of summary.additions ?? []) {
      // A browser without Web Crypto can still display counts.
      names.push(...await addedNames(group).catch(() => []));
      if (names.length >= 3) break;
    }
    const preview = names.slice(0, 3), count = summary.items - preview.length;
    if (preview.length) messages.push(t(count ? "notificationAddedMore" : "notificationAdded", { count, names: preview.join(", ") }));
    else messages.push(t(summary.items === 1 ? "notificationItemsOne" : "notificationItems", { count: summary.items }));
  }
  if (summary.shops) messages.push(t(summary.shops === 1 ? "notificationShopsOne" : "notificationShops", { count: summary.shops }));
  return messages.join(" ");
}
