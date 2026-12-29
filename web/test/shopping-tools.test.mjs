import test from "node:test";
import assert from "node:assert/strict";
import { categories } from "../src/categories.mjs";
import { DAY, reviewCandidates, ShoppingChoices, localShoppingRecords } from "../src/shopping.mjs";
import { aisleOrder, ShoppingBaseline, ShoppingSession, purchaseFile, purchaseFileName, purchaseTable } from "../src/shopping-tools.mjs";

test("forgetting an account removes inaccessible lists and recovery copies but preserves other accounts", () => {
  const values = new Map([["usuals-language", "it"]]);
  const storage = {
    get length() { return values.size; }, key: i => [...values.keys()][i],
    setItem: (key, value) => values.set(key, value), getItem: key => values.get(key) ?? null,
    removeItem: key => values.delete(key),
  };
  const old = new ShoppingChoices(storage, "a:old");
  storage.setItem(old.key, "{bad");
  assert.equal(old.read().damaged, true);
  old.recover();
  for (const scope of ["a:active", "ab:active"]) {
    new ShoppingChoices(storage, scope).write(value => ({ ...value, muted: ["tea"],
      routes: [["shop", ["FROZEN"]]], pauses: [{ key: "coffee", until: 12 }] }));
  }
  assert.deepEqual(localShoppingRecords(storage, "a"), { lists: 2, copies: 1 });
  assert.equal(values.size, 5);
  assert.throws(() => localShoppingRecords({ ...storage, key: storage.key, removeItem() {} }, "a", true),
    { code: "shoppingStorageUnavailable" });
  assert.deepEqual(localShoppingRecords(storage, "a", true), { lists: 2, copies: 1 });
  assert.deepEqual(localShoppingRecords(storage, "a"), { lists: 0, copies: 0 });
  assert.deepEqual([...values.keys()], ["usuals-language", "usuals-shopping-v1:ab:active"]);
  const other = new ShoppingChoices(storage, "ab:active");
  assert.deepEqual(other.paused(11), ["coffee"]);
  assert.deepEqual(other.paused(12), []);
  assert.deepEqual(other.read().routes, [["shop", ["FROZEN"]]]);
});

test("saved aisle order belongs to its store and preserves new categories", () => {
  const routes = [["market", ["DAIRY", "FROZEN", "STALE", "DAIRY"]]];
  assert.deepEqual(aisleOrder(routes, "chemist"), categories);
  const preferred = ["DAIRY", "FROZEN"];
  assert.deepEqual(aisleOrder(routes, "market"), [...preferred, ...categories.filter(id => !preferred.includes(id))]);
});

test("shopping additions are tracked by identity across filters, edits and repeated renders", () => {
  const initial = [{ id: "milk" }, { id: "soap" }];
  const baseline = new ShoppingBaseline(initial);
  const incoming = { id: "milk-2" };
  assert.deepEqual(baseline.additions([{ id: "milk", checked: false }, incoming]), [incoming]);
  assert.deepEqual(baseline.additions([initial[1]]), []);
  assert.deepEqual(baseline.additions([incoming]), [incoming]);
  baseline.mark(incoming);
  assert.deepEqual(baseline.additions([...initial, { ...incoming }]), []);
});

const bought = (tripId, boughtAt, quantity, unit = "LITRE", key = "milk") =>
  ({ tripId, boughtAt, key, quantity, unit });

function milkHint(projection) {
  const trips = Object.fromEntries(Object.values(projection.purchases).map(row => [row.tripId, { closedAt: row.boughtAt }]));
  return reviewCandidates({ rows: {}, tombstones: {}, trips, ...projection }, 2 * DAY).find(item => item.key === "milk")?.hint ?? null;
}

test("an older ninth trip cannot break a tie in the review window", () => {
  const purchases = { a: bought("first", 1, "1.0"), b: bought("second", 2, "2.0"), c: bought("old", 0, "1.0") };
  for (let i = 3; i <= 8; i++) purchases[i] = bought("trip" + i, i, "2.0", "LITRE", "tea");
  assert.equal(milkHint({ purchases }), null);
  delete purchases[3];
  assert.equal(milkHint({ purchases }).quantity, "1.0");
});

test("amounts group canonical aliases and equivalent units while excluding future and duplicate votes", () => {
  const purchases = { a: bought("first", 1, "1.0"), b: bought("first", 2, "1000.0", "MILLILITRE"),
    future: bought("later", 3 * DAY, "1.0"), other: bought("third", 4, "1.0", "LITRE", "water") };
  const projection = { aliases: { leche: "milk" }, purchases };
  assert.equal(milkHint(projection), null);
  purchases.c = bought("second", 3, "1000.0", "MILLILITRE", "leche");
  assert.deepEqual(milkHint(projection), { quantity: "1000.0", unit: "MILLILITRE" });
  purchases.d = bought("second", 4, "2.0");
  assert.equal(milkHint(projection), null);
});

test("ambiguous shops occupy a slot in the last five and tied quantities give no hint", () => {
  const purchases = { old: bought("old", 0, "1.0"), a: bought("one", 1, "1.0"), b: bought("two", 2, "1.0"),
    c: bought("three", 3, "2.0"), d: bought("four", 4, "2.0"), e: bought("five", 5, null) };
  assert.equal(milkHint({ purchases }), null);
  purchases.e = bought("five", 5, "1.0");
  assert.deepEqual(milkHint({ purchases }), { quantity: "1.0", unit: "LITRE" });
});

test("purchase export preserves Unicode, quotes, empty cells and UTC dates independently of the browser locale", () => {
  const projection = { trips: { first: { closedAt: 2000 } }, purchases: {
    milk: { ...bought("first", 1000, "1.0"), name: 'Leche, "fresca"', store: "Mercadò" },
    fruit: { tripId: "first", name: "Orange", boughtAt: 1500 },
  } };
  assert.equal(purchaseTable(projection), [
    '"shop_utc","picked_utc","name","quantity","unit","store"',
    '"1970-01-01T00:00:02.000Z","1970-01-01T00:00:01.000Z","Leche, ""fresca""","1.0","LITRE","Mercadò"',
    '"1970-01-01T00:00:02.000Z","1970-01-01T00:00:01.500Z","Orange","","",""',
    "",
  ].join("\r\n"));
});

test("the purchase file opens with accents in Excel and is named after its list and day", async () => {
  const projection = { trips: { first: { closedAt: 2000 } }, purchases: { a: { ...bought("first", 1000, "1.0"), name: "Caffè" } } };
  const bytes = new Uint8Array(await purchaseFile(projection).arrayBuffer());
  assert.deepEqual([...bytes.subarray(0, 3)], [0xef, 0xbb, 0xbf]);
  assert.equal(new TextDecoder().decode(bytes), purchaseTable(projection));
  const day = new Date(2026, 0, 5, 23, 59);
  assert.equal(purchaseFileName("Müsli & Co", day), "Müsli & Co 2026-01-05.csv");
  assert.equal(purchaseFileName("../a:b\n?", day), "a b 2026-01-05.csv");
  assert.equal(purchaseFileName("***", day), "usuals 2026-01-05.csv");
});

test("shopping mode, its baseline and the store filter survive a reload for the same account until they end", () => {
  const values = new Map(), storage = { getItem: key => values.get(key) ?? null, setItem: (key, value) => values.set(key, value), removeItem: key => values.delete(key) };
  const before = new ShoppingSession(storage, "alice");
  before.start("list", [{ id: "milk" }]); before.filter("list", "Market"); before.mark("list", [{ id: "tea" }]); before.filter("other", "Chemist");
  const after = new ShoppingSession(storage, "alice");
  assert.deepEqual(after.baseline("list").additions([{ id: "milk" }, { id: "tea" }, { id: "eggs" }]), [{ id: "eggs" }]);
  assert.deepEqual([after.store("list"), after.store("other"), after.baseline("other")], ["Market", "Chemist", undefined]);
  assert.equal(new ShoppingSession(storage, "bob").baseline("list"), undefined);
  after.stop("list"); after.filter("list", null); after.filter("other", null);
  assert.equal(values.size, 0);
  for (const damaged of ["{bad", "{\"userId\":\"alice\",\"lists\":{\"list\":null}}"]) {
    storage.setItem("usuals-shopping-session", damaged);
    assert.equal(new ShoppingSession(storage, "alice").baseline("list"), undefined);
  }
  const blocked = new ShoppingSession(null, "alice");
  blocked.start("list", []); assert.ok(blocked.baseline("list"));
});
