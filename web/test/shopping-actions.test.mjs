import test from "node:test";
import assert from "node:assert/strict";
import { ListStore, ListsApi } from "../src/lists.mjs";
import { CaptureRequests, CheckQueue, checkoutScope, completion } from "../src/shopping-actions.mjs";

const list = id => ({ id, seq: 1, projection: { rows: {}, tombstones: {}, aliases: {}, seen: {} } });

test("capture retries the lost batch with its original identities and retains earlier outcomes", async () => {
  const draft = new CaptureRequests(), groceries = list("groceries"), calls = [];
  const items = Array.from({ length: 101 }, (_, index) => ({ name: "item " + index }));
  const text = items.map(item => item.name).join(", ");
  const api = new ListsApi({
    store: new ListStore(), csrf: () => "synthetic",
    transport: async (_, { body }) => {
      calls.push(structuredClone(body.intents));
      if (calls.length === 2) throw new Error("reply lost");
      return { list: { ...groceries, seq: calls.length + 1 },
        results: body.intents.map(({ id }) => ({ id, outcome: "applied" })) };
    },
  });
  const first = draft.send(api, groceries, text, items, 123);
  assert.deepEqual(draft.pending(groceries.id), []);
  await assert.rejects(first, /reply lost/);
  assert.deepEqual(draft.pending(groceries.id), [text]);
  assert.deepEqual(draft.pending("other"), []);
  const retry = await draft.send(api, groceries, text, items, 789);
  assert.deepEqual(calls.map(batch => batch.length), [100, 1, 1]);
  assert.deepEqual(calls[2], calls[1]);
  assert.deepEqual(retry.results.map(r => r.id), [...calls[0], ...calls[1]].map(row => row.id));
  assert.deepEqual(draft.pending(groceries.id), []);
});

test("capture refuses to replay after the retained intent window has moved past it", async () => {
  const draft = new CaptureRequests(), a = list("a"), b = list("b");
  let sends = 0;
  const api = { async send() { sends++; throw new Error("offline"); } };
  const submit = target => draft.send(api, target, "Milk", [{ name: "Milk" }], 10);
  a.projection.seen = { anchor: {} };
  await assert.rejects(submit(a), /offline/);
  await assert.rejects(submit(b), /offline/);
  a.projection.seen = Object.fromEntries(Array.from({ length: 1000 }, (_, i) => ["new-" + i, {}]));
  await assert.rejects(submit(a), { code: "captureExpired" });
  assert.equal(sends, 2);
  assert.deepEqual(draft.pending(a.id), []);
  assert.deepEqual(draft.pending(b.id), ["Milk"]);
  draft.clear();
  assert.deepEqual(draft.pending(b.id), []);
});

test("rapid taps serialize per list, skip duplicate taps and keep failed checks unsettled", async () => {
  const queue = new CheckQueue(), order = [];
  let release;
  const hold = new Promise(resolve => { release = resolve; });
  const refresh = () => {};
  const first = queue.enqueue("a", "milk", () => { order.push("first"); return hold; }, refresh);
  queue.enqueue("a", "milk", () => order.push("duplicate"), refresh);
  const second = queue.enqueue("a", "bread", () => { order.push("second"); return true; }, refresh);
  await queue.enqueue("b", "milk", () => { order.push("other"); return true; }, refresh);
  assert.deepEqual(order, ["first", "other"]);
  assert.equal(queue.unsettled("a"), true);
  assert.equal(queue.unsettled("b"), false);
  release(false);
  await Promise.all([first, second]);
  assert.deepEqual(order, ["first", "other", "second"]);
  assert.equal(queue.pending("a", "milk"), false);
  assert.equal(queue.failed("a", "milk"), true);
  queue.acknowledge("b");
  assert.equal(queue.unsettled("a"), true);
  await queue.enqueue("a", "milk", () => true, refresh);
  assert.equal(queue.unsettled("a"), false);
  await queue.enqueue("a", "bread", () => { throw new Error("offline"); }, refresh);
  assert.equal(queue.anyFailed("a"), true);
  queue.acknowledge("a");
  assert.equal(queue.unsettled("a"), false);
});

test("Finish scope includes checked rows at other stores but excludes deleted and archived rows", () => {
  const row = (id, store, checked = true) => ({ id, facts: { store, checked } });
  const projection = { rows: {
    milk: row("milk", "market"), soap: row("soap", "chemist"), tea: row("tea", null),
    bread: row("bread", "market", false), removed: row("removed", "market"),
    archived: { ...row("archived", "chemist"), archived: true },
  }, tombstones: { removed: "delete" } };
  assert.deepEqual(checkoutScope(projection, "market"), { total: 3, hidden: 2 });
  assert.deepEqual(checkoutScope(projection, null), { total: 3, hidden: 0 });
});

test("Finish uses the supplied close, retains conflicts and limits fallback counts to its own trip", () => {
  const run = projection => completion({ intent: { id: "finish" }, list: { projection } },
    { tripId: "trip", rows: [{ id: "milk" }, { id: "tea" }] });
  const closes = { finish: { itemIds: ["milk", "tea"] } };
  assert.deepEqual(run({ closes }), { count: 2, partial: false, remaining: [] });
  assert.deepEqual(run({ closes, conflicts: { finish: {} } }), { count: 2, partial: true, remaining: [] });
  assert.deepEqual(run({ purchases: { milk: { tripId: "trip" }, old: { tripId: "other" } } }),
    { count: 1, partial: true, remaining: ["tea"] });
});

test("adding something else keeps an unconfirmed addition with its original identity", async () => {
  const draft = new CaptureRequests(), a = list("a"), sent = [];
  let online = false;
  const api = { async send(id, commands, { onBatch }) {
    sent.push(commands.map(command => command.id));
    if (!online) throw new Error("reply lost");
    const results = commands.map(({ id }) => ({ id, outcome: "applied" }));
    onBatch(results);
    return { list: a, results };
  } };
  await assert.rejects(draft.send(api, a, "Milk", [{ name: "Milk" }], 10));
  await assert.rejects(draft.send(api, a, "Tea", [{ name: "Tea" }], 11));
  online = true;
  const { added } = await draft.send(api, a, "Eggs", [{ name: "Eggs" }], 12);
  assert.deepEqual(added.map(item => item.name), ["Eggs"]);
  assert.deepEqual(draft.pending("a"), ["Milk", "Tea"]);
  await draft.send(api, a, "Milk", [{ name: "Milk" }], 13);
  assert.deepEqual(sent.at(-1), sent[0]);
  assert.equal(draft.unsettled(id => id === "a"), true);
  assert.equal(draft.unsettled(id => id === "b"), false);
  draft.discard("a", "Tea");
  assert.equal(draft.unsettled(() => true), false);
});
