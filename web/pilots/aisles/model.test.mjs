import test from "node:test";
import assert from "node:assert/strict";
import { suggestedOrder, sampleShops, Sweep, bindTarget } from "./model.mjs";

test("require three consistent single-store sessions and reject ambiguous evidence", () => {
  const sessions = sampleShops(false);
  assert.deepEqual(suggestedOrder("Market A", sessions), ["bakery", "produce", "pantry", "dairy"]);
  assert.equal(suggestedOrder("Market A", sessions.slice(1)), null);
  assert.equal(suggestedOrder("Market A", sampleShops(true)), null);
  for (const change of [{ store: "Market B" }, { confirmed: false }, { checkedAt: 101 }, { category: "unknown" }]) {
    const ambiguous = structuredClone(sessions);
    Object.assign(ambiguous[0][0], change);
    assert.equal(suggestedOrder("Market A", ambiguous), null);
  }
});

test("pass and undo remain reversible through all twenty rows", () => {
  const sweep = new Sweep(Array.from({ length: 20 }, (_, i) => i));
  sweep.act("pass", 0);
  assert.equal(sweep.target, 1);
  sweep.act("check", 1);
  sweep.undo();
  assert.equal(sweep.target, 1);
  sweep.undo();
  assert.equal(sweep.target, 0);
  for (let i = 0; i < 20; i++) sweep.act("check", sweep.target);
  assert.equal(sweep.target, undefined);
  sweep.undo();
  assert.equal(sweep.target, 19);
});

test("touch is pinned to its original item during reordering and ignores vanished targets", () => {
  const sweep = new Sweep([0, 1, 2]);
  const button = new EventTarget();
  bindTarget(button, () => sweep.target, id => sweep.act("check", id));
  button.dispatchEvent(new Event("pointerdown"));
  sweep.ids.reverse();
  button.dispatchEvent(new Event("click"));
  assert.deepEqual([...sweep.checked], [0]);
  button.dispatchEvent(new Event("pointerdown"));
  sweep.ids.shift();
  button.dispatchEvent(new Event("click"));
  assert.deepEqual([...sweep.checked], [0]);
});
