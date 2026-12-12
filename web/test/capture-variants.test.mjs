import test from "node:test";
import assert from "node:assert/strict";
import { collectVariants, saveVariant } from "../src/capture-variants.mjs";

function fixture() {
  const current = { name: "Milk", key: "milk", quantity: "1.0", unit: "LITRE", note: "whole", gtin: "4006381333931", store: "Market" };
  const incoming = { ...current, proposedId: "attempt", rawText: "2 L milk (skim)", quantity: "2.0", note: "skim",
    gtin: "5901234123457", store: "Corner" };
  const list = { id: "home", projection: { aliases: { dairy: "milk" }, tombstones: {},
    rows: { original: { id: "original", facts: current } },
    conflicts: { a: { code: "variant", current, incoming },
      b: { code: "variant", current, incoming: { ...incoming, note: "light", proposedId: "attempt2" } },
      c: { code: "unit", current, incoming } } } };
  const reply = { list, results: [{ id: "a", outcome: "conflict" }, { id: "ok", outcome: "applied" },
    { id: "b", outcome: "conflict" }, { id: "c", outcome: "conflict" }] };
  const queue = new Map(), ordinary = collectVariants(queue, reply);
  return { list, queue, reply, ordinary, entry: queue.get("home/a") };
}

test("all incoming variants stay separate from accepted rows and other failure notices", () => {
  const { queue, reply, entry, ordinary } = fixture();
  assert.deepEqual(ordinary.results.map(row => row.id), ["ok", "c"]);
  assert.deepEqual([...queue.values()].map(item => item.conflict.incoming.note), ["skim", "light"]);
  assert.equal(entry.conflict.current.note, "whole");
  entry.name = "My draft";
  collectVariants(queue, reply);
  assert.equal(queue.size, 2);
  assert.equal(queue.get(entry.key).name, "My draft");
});

test("a variant must have a distinct canonical name and stay on the original active list", async () => {
  const { list, entry } = fixture();
  for (const name of ["Milk", "dairy", "  "]) {
    entry.name = name;
    await assert.rejects(saveVariant(null, list, entry, 1), e => ["invalidName", "conflict_identity"].includes(e.code));
  }
  entry.name = "Skim milk";
  await assert.rejects(saveVariant(null, { ...list, id: "work" }, entry, 1), { code: "not_found" });
  await assert.rejects(saveVariant(null, { ...list, archived: true }, entry, 1), { code: "not_found" });
  delete list.projection.conflicts.a;
  await assert.rejects(saveVariant(null, list, entry, 1), { code: "captureExpired" });
});

test("a dropped response retries only the renamed row with unchanged facts and the same intent", async () => {
  const { list, entry } = fixture(), sent = [];
  entry.name = " Skim milk ";
  const api = { async send(scope, commands) {
    assert.equal(scope, list.id);
    assert.equal(commands.length, 1);
    const [command] = commands;
    sent.push(structuredClone(command));
    const id = command.payload.proposedId;
    list.projection.rows[id] = { id, facts: command.payload };
    if (sent.length === 1) throw new Error("offline");
    return { list, results: [{ id: command.id, outcome: "no_op" }] };
  } };
  await assert.rejects(saveVariant(api, list, entry, 10), /offline/);
  await saveVariant(api, list, entry, 20);
  assert.deepEqual(sent[0], sent[1]);
  assert.equal(sent[0].kind, "reuse");
  const payload = sent[0].payload;
  assert.equal(payload.key, "skim milk");
  assert.equal(payload.name, "Skim milk");
  for (const field of ["rawText", "quantity", "unit", "note", "store", "gtin"]) {
    assert.equal(payload[field], entry.conflict.incoming[field]);
  }
  assert.equal(list.projection.rows.original.facts.quantity, "1.0");
  assert.equal(entry.pending, null);
});

test("a concurrent arrival leaves the conflict open for another name", async () => {
  const { list, entry } = fixture();
  entry.name = "Skim milk";
  const api = { send: async (_, [command]) => ({ list, results: [{ id: command.id, outcome: "no_op" }] }) };
  await assert.rejects(saveVariant(api, list, entry, 10), { code: "conflict_identity" });
  assert.equal(entry.pending, null);
  entry.name = "Milk for tea";
  await saveVariant({ send: async (_, [command]) => ({ list, results: [{ id: command.id, outcome: "applied" }] }) }, list, entry, 20);
});
