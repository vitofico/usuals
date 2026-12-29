import test from "node:test";
import assert from "node:assert/strict";
import { ScreenAwake } from "../src/keep-awake.mjs";

function fixture() {
  const locks = [];
  let refuse = false;
  const awake = new ScreenAwake({ request: async kind => {
    if (refuse) throw new Error("not allowed");
    const lock = { kind, released: false, release: async () => { lock.released = true; } };
    locks.push(lock);
    return lock;
  } });
  return { awake, locks, refuse: value => { refuse = value; }, held: () => locks.filter(lock => !lock.released).length };
}

test("the screen lock is taken once, taken again after the browser ended it, and released at the end", async () => {
  const { awake, locks, held } = fixture();
  await awake.want(false); assert.equal(locks.length, 0);
  await awake.want(true); await awake.want(true);
  assert.deepEqual([locks.length, held()], [1, 1]);
  locks[0].released = true;
  await awake.want(true); assert.deepEqual([locks.length, held()], [2, 1]);
  await awake.want(false); assert.equal(held(), 0);
});

test("a lock granted after shopping ended is given back, and a refusal is asked again", async () => {
  const { awake, held, refuse } = fixture();
  const asking = awake.want(true); await awake.want(false); await asking;
  assert.equal(held(), 0);
  refuse(true); await awake.want(true); assert.equal(held(), 0);
  refuse(false); await awake.want(true); assert.equal(held(), 1);
});

test("a browser without the API is never asked", async () => {
  const awake = new ScreenAwake(undefined);
  assert.equal(awake.supported, false);
  await awake.want(true);
});
