import test from "node:test";
import assert from "node:assert/strict";
import { importSender } from "../src/import-session.mjs";
import { ListsApi, ListStore } from "../src/lists.mjs";

test("lost second reply reuses uncertain IDs while confirmed batches are not submitted again", async () => {
  const calls = [], progress = [];
  let loseReply = true;
  const store = new ListStore();
  const api = new ListsApi({ store, csrf: () => "test", transport: async (_path, options) => {
    calls.push(options.body.intents);
    if (calls.length === 2 && loseReply) { loseReply = false; throw new Error("lost reply"); }
    return { list: { id: "list", seq: calls.length }, results: options.body.intents.map(operation => ({ id: operation.id, outcome: "applied" })) };
  } });
  const items = Array.from({ length: 205 }, (_, i) => ({ name: `Item ${i}` }));
  const send = importSender({ lists: api, occasionPacks: true, listId: "list", projection: () => ({ rows: {}, tombstones: {}, aliases: {} }), now: () => 1 });
  await assert.rejects(send(items, results => progress.push([...results])), /lost reply/);
  assert.equal(progress[0].length, 100);
  assert.ok(calls[0].every(operation => operation.kind === "pack"));
  await send(items.slice(100));
  assert.deepEqual(calls.map(batch => batch.length), [100, 100, 100, 5]);
  assert.deepEqual(calls[1].map(operation => operation.id), calls[2].map(operation => operation.id));
  assert.equal(new Set(calls[0].map(operation => operation.payload.position)).size, 100);
});

test("rejected rows receive fresh IDs on corrected retry, result positions follow IDs", async () => {
  const calls = [], progress = [];
  const send = importSender({ listId: "list", projection: () => ({ rows: {}, tombstones: {}, aliases: {} }), now: () => 1,
    lists: { send: async (_id, operations, { onBatch }) => {
      calls.push(operations);
      onBatch([...operations].reverse().map(operation => ({ id: operation.id, outcome: "rejected" })));
      return {};
    } } });
  await send([{ name: "Milk" }, { name: "Bread" }], results => progress.push(results));
  await send([{ name: "Milk" }]);
  assert.ok(calls[0].every(operation => operation.kind === "reuse"));
  assert.deepEqual(progress[0].map(result => result.index), [1, 0]);
  assert.notEqual(calls[0][0].id, calls[1][0].id);
});
