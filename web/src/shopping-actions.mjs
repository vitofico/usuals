import { captures, intent, isChecked, rows } from "./intents.mjs";

// A failed response may follow a committed batch. Retry only the original unacknowledged IDs.
// Scope these drafts to this page's signed-in lifetime. No browser list replica is persisted.
export class CaptureRequests {
  #requests = new Map();
  clear() { this.#requests.clear(); }
  discard(id) { this.#requests.delete(id); }
  pending(id) {
    const batch = this.#requests.get(id);
    return batch?.sending ? undefined : batch?.text;
  }

  async send(api, list, text, items, now) {
    const { id, projection } = list;
    let batch = this.#requests.get(id);
    if (batch?.text !== text) {
      batch = { text, commands: captures(projection, items, now).map(payload => intent(id, "capture", payload)),
        results: [], anchors: Object.keys(projection.seen ?? {}) };
      this.#requests.set(id, batch);
    } else {
      const known = projection.seen ?? {};
      if (Object.keys(known).length >= 1000 && !batch.anchors.some(key => Object.hasOwn(known, key)) &&
          !Object.hasOwn(known, batch.commands[batch.results.length]?.id)) {
        this.discard(id);
        throw Object.assign(new Error(), { code: "captureExpired" });
      }
    }
    batch.sending = true;
    let reply;
    try {
      reply = await api.send(id, batch.commands.slice(batch.results.length), {
        onBatch: results => batch.results.push(...results),
      });
    } finally { batch.sending = false; }
    if (batch === this.#requests.get(id)) this.discard(id);
    return { ...reply, results: batch.results.length ? batch.results : reply.results };
  }
}

export function checkoutScope(projection, store) {
  const picked = rows(projection).filter(isChecked);
  return { total: picked.length, hidden: store ? picked.filter(row => row.facts.store !== store).length : 0 };
}
export function completion(reply, payload) {
  const projection = reply.list.projection;
  const accepted = new Set(projection.closes?.[reply.intent.id]?.itemIds ??
    Object.entries(projection.purchases ?? {}).filter(([, item]) => item.tripId === payload.tripId).map(([id]) => id));
  const remaining = payload.rows.filter(row => !accepted.has(row.id)).map(row => row.facts?.name ?? row.id);
  return { count: accepted.size, partial: !!remaining.length || !!projection.conflicts?.[reply.intent.id], remaining };
}

// Queue taps independently per list. A completion on another list must never drain this one.
export class CheckQueue {
  #queues = new Map();
  #pending = new Map();
  #failed = new Map();
  pending(listId, id) { return this.#pending.get(listId)?.has(id) ?? false; }
  failed(listId, id) { return this.#failed.get(listId)?.has(id) ?? false; }
  unsettled(listId) { return !!this.#pending.get(listId)?.size || !!this.#failed.get(listId)?.size; }
  anyFailed(listId) { return !!this.#failed.get(listId)?.size; }
  acknowledge(listId) { this.#failed.delete(listId); }
  enqueue(listId, id, write, refresh) {
    if (this.pending(listId, id)) return;
    if (!this.#pending.has(listId)) this.#pending.set(listId, new Set());
    this.#pending.get(listId).add(id);
    this.#failed.get(listId)?.delete(id);
    const task = (this.#queues.get(listId) ?? Promise.resolve()).catch(() => {}).then(write)
      .catch(() => false).then(ok => {
        if (!ok) {
          if (!this.#failed.has(listId)) this.#failed.set(listId, new Set());
          this.#failed.get(listId).add(id);
        }
        this.#pending.get(listId).delete(id);
        if (!this.#pending.get(listId).size) this.#pending.delete(listId);
        if (this.#queues.get(listId) === task) this.#queues.delete(listId);
        refresh();
      });
    this.#queues.set(listId, task);
    refresh();
    return task;
  }
}
