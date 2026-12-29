import { captures, intent, isChecked, rows } from "./intents.mjs";

// A failed response may follow a committed batch. Retry only the original unacknowledged IDs.
// Scope these drafts to this page's signed-in lifetime. No browser list replica is persisted.
export class CaptureRequests {
  // By list, then by the submitted text: adding something else must not drop an earlier unconfirmed addition.
  #requests = new Map();
  /** Whether any addition to a list that `counts` is on its way or still unconfirmed. */
  unsettled(counts) { return [...this.#requests.keys()].some(counts); }
  clear() { this.#requests.clear(); }
  discard(id, text) {
    const batches = this.#requests.get(id);
    batches?.delete(text);
    if (!batches?.size) this.#requests.delete(id);
  }
  /** The texts of additions without an answer, oldest first. */
  pending(id) {
    return [...this.#requests.get(id)?.values() ?? []].filter(batch => !batch.sending).map(batch => batch.text);
  }

  async send(api, list, text, items, now) {
    const { id, projection } = list;
    let batch = this.#requests.get(id)?.get(text);
    if (!batch) {
      batch = { text, commands: captures(projection, items, now).map(payload => intent(id, "capture", payload)),
        results: [], anchors: Object.keys(projection.seen ?? {}) };
      if (!this.#requests.has(id)) this.#requests.set(id, new Map());
      this.#requests.get(id).set(text, batch);
    } else {
      const known = projection.seen ?? {};
      if (Object.keys(known).length >= 1000 && !batch.anchors.some(key => Object.hasOwn(known, key)) &&
          !Object.hasOwn(known, batch.commands[batch.results.length]?.id)) {
        this.discard(id, text);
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
    if (batch === this.#requests.get(id)?.get(text)) this.discard(id, text);
    const results = batch.results.length ? batch.results : reply.results;
    const accepted = new Set(results.filter(({ outcome }) => ["applied", "merged", "no_op"].includes(outcome)).map(result => result.id));
    return { ...reply, results, added: batch.commands.filter(command => accepted.has(command.id)).map(command => command.payload) };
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

/** The most intents the server takes in one request. */
const BATCH = 100;
// Queue taps independently per list. A completion on another list must never drain this one.
// Ticks made while a request is on its way leave together in the next one. `send` gets them in the order they were made
// and says for each whether it was saved. A request that fails marks its own ticks only.
export class CheckQueue {
  #last = new Map();
  #pending = new Map();
  #failed = new Map();
  constructor(send, refresh) { Object.assign(this, { send, refresh }); }
  /** Whether any tick still waits for its answer. */
  get sending() { return this.#pending.size > 0; }
  pending(listId, id) { return this.#pending.get(listId)?.has(id) ?? false; }
  failed(listId, id) { return this.#failed.get(listId)?.has(id) ?? false; }
  unsettled(listId) { return !!this.#pending.get(listId)?.size || !!this.#failed.get(listId)?.size; }
  anyFailed(listId) { return !!this.#failed.get(listId)?.size; }
  acknowledge(listId) { this.#failed.delete(listId); }
  enqueue(listId, tick) {
    if (this.pending(listId, tick.id)) return;
    if (!this.#pending.has(listId)) this.#pending.set(listId, new Set());
    this.#pending.get(listId).add(tick.id);
    this.#failed.get(listId)?.delete(tick.id);
    let batch = this.#last.get(listId);
    if (!batch || batch.sent || batch.ticks.length === BATCH) {
      const previous = batch?.task ?? Promise.resolve();
      batch = { ticks: [], sent: false };
      batch.task = previous.catch(() => {}).then(() => this.#send(listId, batch));
      this.#last.set(listId, batch);
    }
    batch.ticks.push(tick);
    this.refresh(listId, [tick]);
    return batch.task;
  }
  async #send(listId, batch) {
    batch.sent = true;
    let saved = [];
    try { saved = await this.send(listId, batch.ticks); } catch { /* None of them is known to be saved. */ }
    const pending = this.#pending.get(listId);
    batch.ticks.forEach(({ id }, index) => {
      if (!saved[index]) {
        if (!this.#failed.has(listId)) this.#failed.set(listId, new Set());
        this.#failed.get(listId).add(id);
      }
      pending.delete(id);
    });
    if (!pending.size) this.#pending.delete(listId);
    if (this.#last.get(listId) === batch) this.#last.delete(listId);
    this.refresh(listId, batch.ticks);
  }
}
