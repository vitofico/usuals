import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { readFileSync } from "node:fs";
import { units, isUnit } from "../src/units.mjs";
import { PackVersionError, validatePacks, packFacts, mergePacks, readPackArchive } from "../src/occasion-packs.mjs";
import { ShoppingChoices, addAgain } from "../src/shopping.mjs";
globalThis.crypto ??= webcrypto;
const pack = { id: "picnic", name: "Picnic", items: [{ id: "milk", name: "Whole milk", amount: 2, unit: "LITRE", note: "For visitors", store: "Market", category: "DAIRY" }] };
const p = { rows: { milk: { id: "milk", facts: { name: "Milk", key: "milk", quantity: "3.0", unit: "LITRE", checked: true } } }, aliases: { "whole milk": "milk" }, tombstones: {} };
test("packs round trip with details and support Android full archives and browser pack exports", () => {
  assert.deepEqual(readPackArchive(JSON.stringify({ formatVersion: 1, occasionPacks: [pack] })), [pack]);
  assert.deepEqual(readPackArchive(JSON.stringify({ formatVersion: 4, personalShopping: { packs: [pack] } })), [pack]);
  assert.deepEqual(mergePacks([pack], [pack]), [pack]);
  assert.throws(() => mergePacks([pack], [{ ...pack, name: "Changed" }]));
  assert.deepEqual(packFacts(pack.items[0]), { ...pack.items[0], quantity: "2.0" });
});
test("pack review and confirmation skip checked aliases while ordinary reuse can buy checked rows again", () => {
  assert.equal(addAgain(p, pack.items.map(packFacts), 1, true).length, 0);
  assert.equal(addAgain(p, pack.items.map(packFacts), 1).length, 1);
  const unchecked = structuredClone(p); unchecked.rows.milk.facts.checked = false;
  assert.equal(addAgain(unchecked, pack.items.map(packFacts), 1, true).length, 0);
  const empty = { rows: {}, aliases: {}, tombstones: {} };
  const payload = addAgain(empty, [packFacts(pack.items[0]), packFacts(pack.items[0])], 1, true);
  assert.equal(payload.length, 1); assert.equal(payload[0].note, "For visitors"); assert.equal(payload[0].store, "Market");
  assert.equal(payload[0].quantity, "2.0");
});
test("local pack preferences persist and isolate accounts and lists without discarding old favorites", () => {
  const data = new Map(), storage = { getItem: key => data.get(key) ?? null, setItem: (key, value) => data.set(key, value) };
  const alice = new ShoppingChoices(storage, "alice:list");
  alice.write(value => ({ ...value, favorites: [{ name: "Bread" }], packs: [pack] }));
  assert.deepEqual(new ShoppingChoices(storage, "alice:list").read().packs, [pack]);
  assert.equal(new ShoppingChoices(storage, "bob:list").read().packs, undefined);
  assert.equal(new ShoppingChoices(storage, "alice:other-list").read().packs, undefined);
  assert.throws(() => alice.write(value => ({ ...value, packs: [{ ...pack, name: " " }] })));
  assert.deepEqual(alice.read().packs, [pack]);
  data.set(alice.key, "broken");
  assert.throws(() => alice.write(value => value), { code: "shoppingRecoveryRequired" });
  assert.equal(data.get(alice.key), "broken");
});
test("bounds and quantities reject invalid imports without guessing units or conversions", () => {
  for (const item of [{ ...pack.items[0], amount: Infinity }, { ...pack.items[0], unit: "cup" }, { ...pack.items[0], amount: null }, { ...pack.items[0], note: "x".repeat(1001) }]) {
    assert.throws(() => validatePacks([{ ...pack, items: [item] }]));
  }
  assert.throws(() => validatePacks([pack, pack]));
  const many = (count, size) => Array.from({ length: count }, (_, p) => ({ id: "p" + p, name: "Pack", items: Array.from({ length: size }, (_, i) => ({ id: "i" + i, name: "Milk" })) }));
  for (const [count, size] of [[101, 1], [11, 190]]) {
    assert.throws(() => validatePacks(many(count, size)));
    // A saved pack over a limit is left out, and one that is not usable counts for nothing.
    const saved = new ShoppingChoices({ getItem: () => JSON.stringify({ packs: [{ ...pack, name: "" }, ...many(count, size), { ...pack, id: "p0" }] }) }, "limit").read();
    assert.equal(saved.packs.length, count - 1); assert.equal(saved.damaged, true);
  }
  assert.throws(() => validatePacks([{ ...pack, items: Array.from({ length: 201 }, (_, i) => ({ ...pack.items[0], id: String(i) })) }]));
});

test("damaged packs preserve valid favourites and archive the original only after recovery", () => {
  const data = new Map(), storage = { getItem: key => data.get(key) ?? null, setItem: (key, value) => data.set(key, value) };
  const choices = new ShoppingChoices(storage, "recovery:list");
  const original = JSON.stringify({ favorites: [{ name: "Bread" }], muted: ["milk"], packs: [pack, { id: "bad" }] });
  data.set(choices.key, original);
  assert.equal(choices.read().damaged, true);
  assert.equal(choices.read().favorites[0].name, "Bread");
  assert.deepEqual(choices.read().packs, [pack]);
  assert.equal(data.get(choices.key), original);
  assert.throws(() => choices.write(value => value), { code: "shoppingRecoveryRequired" });
  choices.recover();
  assert.equal(data.get(`${choices.key}:recovery`), original);
  assert.equal(choices.read().damaged, undefined);
  assert.deepEqual(choices.read().muted, ["milk"]);
});

test("standalone packs and Android full archives preserve the shared unit vocabulary and saved pack", () => {
  const file = readFileSync(new URL("../../app/src/test/resources/pack-roundtrip.json", import.meta.url), "utf8");
  const [saved] = readPackArchive(file);
  assert.deepEqual(saved.items.map(item => item.unit), units);
  assert.ok(units.every(isUnit));
  const favorites = saved.items.map(({ name, unit }) => ({ name, unit, quantity: "1.0" }));
  const choices = new ShoppingChoices({ getItem: () => JSON.stringify({ favorites }) }, "test");
  assert.deepEqual(choices.read().favorites, favorites);
  const items = saved.items.map(({ id, name, amount, unit }) => ({ id, name, amount, unit, gtin: null, store: null, category: null }));
  const android = { id: saved.id, name: saved.name, items };
  for (const formatVersion of [3, 4]) {
    const incoming = readPackArchive(JSON.stringify({ formatVersion, personalShopping: { packs: [android, pack] } }));
    const result = mergePacks([saved], incoming);
    assert.deepEqual(result, [saved, pack]);
    assert.equal(result[0], saved);
  }
  for (const changed of [[...items].reverse(), [{ ...items[0], amount: 2 }, ...items.slice(1)]]) {
    assert.throws(() => mergePacks([saved], [pack, { ...android, items: changed }]), /conflict/);
  }
  for (const formatVersion of [undefined, 999, "1"]) {
    for (const envelope of [{ occasionPacks: [saved] }, { personalShopping: { packs: [saved] } }]) {
      assert.throws(() => readPackArchive(JSON.stringify({ formatVersion, ...envelope })), PackVersionError);
    }
  }
});

test("pack entries need a usable normalized identity", () => {
  assert.throws(() => validatePacks([{ id: "p", name: "Party", items: [{ id: "i", name: "½" }] }]));
});
