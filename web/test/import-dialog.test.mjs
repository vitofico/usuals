import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { importDialog } from "../src/import-dialog.mjs";

const dictionary = JSON.parse(readFileSync(new URL("../locales/en.json", import.meta.url), "utf8"));
const packFolder = new URL("../../core/parse/src/main/resources/input-language/", import.meta.url);
const packs = readdirSync(packFolder).filter(name => name.endsWith(".properties")).map(name =>
  Object.fromEntries(readFileSync(new URL(name, packFolder), "utf8").split("\n")
    .filter(line => line.includes("=") && !line.startsWith("#"))
    .map(line => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1)])));
const t = (key, values = {}) => dictionary[key]?.replace(/\{([a-z]+)\}/g, (_, name) => values[name]) ?? key;

const page = { activeElement: null, body: {} };
// A small element fixture exercises the real dialog callbacks without a browser or transport.
function el(tag, attributes = {}, ...children) {
  return {
    tag, value: "", ...attributes, children: children.flat(Infinity).filter(child => child != null), listeners: new Map(),
    get textContent() { return this.children.map(child => typeof child === "string" ? child : child.textContent).join(""); },
    set textContent(value) { this.children = [String(value)]; },
    append(...items) { this.children.push(...items.flat(Infinity).filter(child => child != null)); },
    replaceChildren(...items) { this.children = []; this.append(...items); },
    setAttribute(name, value) { this[name] = value; },
    removeAttribute(name) { delete this[name]; },
    addEventListener(name, callback) { this.listeners.set(name, callback); },
    removeEventListener(name) { this.listeners.delete(name); },
    ownerDocument: page, isConnected: true,
    focus() { page.activeElement = this; },
    querySelectorAll(selector) {
      const selectors = selector.split(", ");
      return descendants(this).filter(node => selectors.some(part => part === node.tag ||
        part === "input[data-existing]" && node.tag === "input" && node["data-existing"]));
    },
  };
}
function descendants(node) {
  return node.children.flatMap(child => typeof child === "object" ? [child, ...descendants(child)] : []);
}
function fixture(server = null, overrides = {}) {
  let root, cleanup, closed = false;
  const sent = [], dialog = el("dialog");
  const button = (name, onclick) => el("button", { onclick }, name);
  importDialog({ el, button, t, dialog, packs, origins: [], server,
    projection: () => ({ rows: {}, tombstones: {}, aliases: {} }),
    valid: () => true, capture: async items => { sent.push(items); }, finished: async () => {},
    openDialog: (content, dispose) => { root = content; cleanup = dispose; }, closeDialog: () => { closed = true; cleanup(); },
    ...overrides,
  });
  const find = predicate => descendants(root).find(predicate);
  const review = () => find(node => node.tag === "section" && node.children[0]?.tag === "h3");
  return { sent, find, review, isClosed: () => closed, close: () => cleanup(),
    click: text => find(node => node.tag === "button" && node.textContent === text).onclick(),
    source: text => find(node => node.class === "source-choices").children.find(node => node.textContent === text).onclick(),
  };
}

test("local review explains confirmation, omits duplicate labels, and preserves source facts when adding", async () => {
  const ui = fixture();
  ui.find(node => node.id === "import-markdown").value = "Carrots\n  Apples  \n2 kg potatoes, washed";
  await ui.click(t("importReview"));
  assert.equal(ui.review().hidden, false);
  assert.equal(ui.review().children[1].textContent, t("importMarkdownReviewHelp"));
  assert.doesNotMatch(ui.review().textContent, /Model results can be wrong/);
  const rows = ui.find(node => node.class === "import-review").children;
  assert.deepEqual(rows.map(row => descendants(row).filter(node => node.class === "helper").map(node => node.textContent).filter(Boolean)),
    [[], [], [t("quantityLabel", { amount: 2, unit: t("KILOGRAM") }), "2 kg potatoes, washed"]]);
  await ui.click(t("importAdd", { count: 3 }));
  assert.deepEqual(ui.sent[0].map(({ name, rawText, note, quantity, unit }) => ({ name, rawText, note, quantity, unit })), [
    { name: "Carrots", rawText: "Carrots", note: null, quantity: null, unit: null },
    { name: "Apples", rawText: "Apples", note: null, quantity: null, unit: null },
    { name: "potatoes", rawText: "2 kg potatoes, washed", note: "2 kg potatoes, washed", quantity: "2.0", unit: "KILOGRAM" },
  ]);
});

test("photo and server-text modes retain the model warning after a local review", async () => {
  const previous = globalThis.fetch, sent = [];
  globalThis.fetch = async (path, options) => {
    sent.push({ path, options });
    return Response.json(path === "/v1/ai/settings" ?
      { selected: "synthetic", revision: "synthetic-revision", dailyLimit: 10, used: 0, profiles: [] } :
      { items: [{ name: "Carrots", amount: 2, unit: "PIECE" }] });
  };
  let ui;
  try {
    ui = fixture({ csrf: "synthetic-csrf" });
    await new Promise(resolve => setImmediate(resolve));
    ui.find(node => node.id === "import-markdown").value = "Carrots";
    await ui.click(t("importReview"));
    await ui.click(t("importBack"));
    ui.source(t("importPhoto"));
    assert.equal(ui.review().children[1].textContent, t("importReviewHelp"));
    ui.source(t("importRecipeText"));
    const input = ui.find(node => node.tag === "textarea" && node["aria-label"] === t("importRecipeText"));
    const pane = ui.find(node => node.tag === "section" && node.children.includes(input));
    input.value = "x".repeat(30001);
    input.listeners.get("input")();
    assert.ok(pane.children.filter(node => node.tag === "button").every(node => node.disabled));
    input.value = "Navigation\n2 carrots\nComments";
    input.listeners.get("input")();
    input.value = "2 carrots";
    input.listeners.get("input")();
    await ui.click(t("captureLocal"));
    assert.equal(ui.review().children[1].textContent, t("importMarkdownReviewHelp"));
    assert.equal(sent.length, 1);
    assert.equal(sent[0].path, "/v1/ai/settings");
    assert.match(ui.review().textContent, /2 carrots/);
    await ui.click(t("importBack"));
    assert.equal(pane.hidden, false);
    assert.equal(ui.find(node => node.id === "import-markdown").value, "Carrots");
    assert.equal(input.value, "2 carrots");
    await pane.children.find(node => node.tag === "button").onclick();
    assert.equal(ui.review().hidden, false);
    assert.equal(ui.review().children[1].textContent, t("importReviewHelp"));
    assert.match(ui.review().textContent, /Model results can be wrong/);
    assert.equal(sent.length, 2);
    assert.equal(sent[1].path, "/v1/ai/text");
    assert.equal(JSON.parse(sent[1].options.body).text, input.value);
    const row = ui.find(node => node.class === "import-review").children[0];
    assert.deepEqual(descendants(row).filter(node => node.class === "helper").map(node => node.textContent).filter(Boolean),
      [t("quantityLabel", { amount: 2, unit: t("PIECE") })]);
  } finally { ui?.close(); globalThis.fetch = previous; }
});

test("mixed import outcomes retain only unresolved selections and corrections for retry", async () => {
  const batches = [];
  const ui = fixture(null, { capture: async (items, progress) => {
    batches.push(items);
    page.activeElement = page.body;
    const results = items.map((_, index) => ({ index, outcome: batches.length === 1 && index === 1 ? "rejected" : "applied" }));
    progress(results);
    return { results };
  } });
  ui.find(node => node.id === "import-markdown").value = "Carrots\nApples";
  await ui.click(t("importReview"));
  const add = ui.find(node => node.textContent === t("importAdd", { count: 2 }));
  add.focus();
  await add.onclick();
  assert.equal(ui.isClosed(), false);
  assert.equal(ui.find(node => node.class === "dialog-error").textContent, t("importFailed"));
  assert.equal(page.activeElement, add);
  await ui.click(t("importAdd", { count: 1 }));
  assert.equal(ui.isClosed(), true);
  assert.deepEqual(batches.map(items => items.map(item => item.name)), [["Carrots", "Apples"], ["Apples"]]);
});

test("correcting an existing Markdown item recomputes alias availability without rebuilding the input", async () => {
  const ui = fixture(null, { projection: () => ({ rows: { milk: { id: "milk", facts: { key: "milk", name: "Milk" } } }, tombstones: {}, aliases: { leche: "milk" } }) });
  ui.find(node => node.id === "import-markdown").value = "Leche";
  await ui.click(t("importReview"));
  const row = ui.find(node => node.class === "import-review").children[0];
  const checkbox = descendants(row).find(node => node.type === "checkbox");
  assert.equal(checkbox.disabled, true);
  const correction = descendants(row).find(node => node.tag === "input" && node.value === "Leche");
  correction.oninput({ target: { value: "Apples" } });
  assert.equal(checkbox.disabled, false);
  assert.equal(descendants(row).find(node => node.tag === "strong").textContent, "Apples");
  checkbox.onchange(); // Explicit selection remains the person's choice.
  ui.close();
});

test("confirmed first import batch remains recorded when a later network request fails", async () => {
  let calls = 0;
  const ui = fixture(null, { capture: async (_items, progress) => {
    calls++;
    if (calls === 1) { progress([{ index: 0, outcome: "applied" }]); throw new Error("offline"); }
    return undefined;
  } });
  ui.find(node => node.id === "import-markdown").value = "Carrots\nApples";
  await ui.click(t("importReview"));
  await ui.click(t("importAdd", { count: 2 }));
  assert.equal(ui.isClosed(), false);
  assert.match(ui.find(node => node.class === "helper" && node.role === "status" && node.textContent.includes("accepted")).textContent, /1 rows accepted/);
  await ui.click(t("importAdd", { count: 1 }));
  assert.equal(ui.isClosed(), true);
});

test("recipe total defaults to keep, rechecks a concurrent change and submits one guarded edit", async () => {
  const projection = { rows: { rice: { id: "rice", facts: { key: "rice", name: "Rice", quantity: "500.0", unit: "GRAM" },
    revisions: { name: "name", quantity: "first" }, lifecycle: "created" } }, aliases: {}, tombstones: {} };
  const writes = [];
  const ui = fixture(null, { projection: () => projection, setTotal: async change => {
    writes.push(change);
    Object.assign(projection.rows.rice.facts, change.changes);
    return true;
  } });
  ui.find(node => node.id === "import-markdown").value = "0.75 kg rice";
  await ui.click(t("importReview"));
  assert.match(ui.review().textContent, /Still needed 250/);
  await ui.click(t("captureSetTotal"));
  await ui.click(t("cancel"));
  assert.equal(writes.length, 0);
  assert.equal(ui.isClosed(), false);
  await ui.click(t("captureSetTotal"));
  projection.rows.rice.facts.quantity = "600.0";
  projection.rows.rice.revisions.quantity = "second";
  await ui.click(t("captureSetTotal"));
  assert.equal(writes.length, 0);
  assert.match(ui.review().textContent, /Still needed 150/);
  assert.equal(ui.find(n => n.class === "dialog-error").textContent, t("captureChanged"));
  await ui.click(t("captureSetTotal"));
  await ui.click(t("captureSetTotal"));
  assert.equal(writes.length, 1);
  assert.deepEqual(writes[0].expected, { quantity: "second", lifecycle: "created", check: null, name: "name", rawText: null, position: null, store: null, note: null });
  assert.equal(writes[0].target, "rice");
  assert.equal(writes[0].changes.quantity, "0.75");
  assert.equal(writes[0].changes.unit, "KILOGRAM");
  assert.doesNotMatch(ui.review().textContent, /Still needed/);
  ui.close();
});

test("each review redraw reads and indexes the list once and respects preceding corrections", async () => {
  let snapshots = 0, scans = 0;
  const listed = { milk: { id: "milk", facts: { key: "milk", name: "Milk" } } };
  const ui = fixture(null, { projection: () => {
    snapshots++;
    return { get rows() { scans++; return listed; }, aliases: { leche: "milk" }, tombstones: {} };
  } });
  ui.find(node => node.id === "import-markdown").value = "Bread\nApples\nLeche\nPears";
  await ui.click(t("importReview"));
  const rows = ui.find(node => node.class === "import-review").children;
  const disabled = () => rows.map(row => descendants(row).find(node => node.type === "checkbox").disabled);
  const input = descendants(rows[0]).find(node => node.tag === "input" && node.value === "Bread");
  assert.deepEqual([snapshots, scans], [1, 1]);
  assert.deepEqual(disabled(), [false, false, true, false]);
  input.oninput({ target: { value: "Apples" } });
  assert.deepEqual([snapshots, scans], [2, 2]);
  assert.deepEqual(disabled(), [false, true, true, false]);
  input.oninput({ target: { value: "Leche" } });
  assert.deepEqual([snapshots, scans], [3, 3]);
  assert.deepEqual(disabled(), [true, false, true, false]);
  ui.close();
});

test("an alias collision introduced during confirmation blocks edits and keeps the existing key disabled", async () => {
  const projection = { rows: { rice: { id: "rice", facts: { key: "rice", name: "Rice", quantity: "500.0", unit: "GRAM" } } },
    aliases: { arroz: "rice" }, tombstones: {} };
  const writes = [];
  const ui = fixture(null, { projection: () => projection, setTotal: async change => writes.push(change) });
  ui.find(node => node.id === "import-markdown").value = "0.75 kg rice\n2 apples";
  await ui.click(t("importReview"));
  await ui.click(t("captureSetTotal"));
  const second = ui.find(node => node.class === "import-review").children[1];
  descendants(second).find(node => node.type === "number").oninput({ target: { value: "3" } });
  assert.ok(ui.find(node => node.tag === "button" && node.textContent === t("cancel") && descendants(ui.review()).includes(node)));
  projection.rows.other = { id: "other", facts: { key: "arroz", name: "Arroz", quantity: "400.0", unit: "GRAM" } };
  await ui.click(t("captureSetTotal"));
  assert.equal(writes.length, 0);
  assert.equal(ui.find(n => n.class === "dialog-error").textContent, t("captureChanged"));
  assert.equal(descendants(ui.review()).find(n => n.type === "checkbox").disabled, true);
  assert.equal(ui.find(n => n.tag === "button" && n.textContent === t("captureSetTotal")), undefined);
  ui.close();
});

test("only selected rows reserve identities and submit resolves the latest aliases", async () => {
  const projection = { rows: {}, tombstones: {}, aliases: { leche: "milk" } };
  const ui = fixture(null, { projection: () => projection });
  ui.find(node => node.id === "import-markdown").value = "Leche\nApples";
  await ui.click(t("importReview"));
  const [first, second] = ui.find(node => node.class === "import-review").children;
  const checkbox = descendants(first).find(node => node.type === "checkbox");
  checkbox.checked = false;
  checkbox.onchange();
  descendants(second).find(node => node.tag === "input" && node.value === "Apples").oninput({ target: { value: "Leche" } });
  assert.equal(descendants(second).find(node => node.type === "checkbox").disabled, false);
  projection.aliases.leche = "cream";
  await ui.click(t("importAdd", { count: 1 }));
  assert.deepEqual(ui.sent[0].map(item => item.key), ["cream"]);
});

const settle = () => new Promise(resolve => setImmediate(resolve));
async function serverText(answer, check, overrides = {}) {
  const previous = globalThis.fetch;
  globalThis.fetch = async path => path === "/v1/ai/settings" ?
    Response.json({ selected: "synthetic", revision: "synthetic-revision", dailyLimit: 10, used: 0, profiles: [] }) : answer();
  let ui;
  try {
    ui = fixture({ csrf: "synthetic-csrf" }, overrides);
    await settle();
    ui.source(t("importRecipeText"));
    const input = ui.find(node => node.tag === "textarea" && node["aria-label"] === t("importRecipeText"));
    input.value = "2 carrots"; input.listeners.get("input")();
    const read = descendants(ui.find(node => node.tag === "section" && node.children.includes(input))).find(node => node.tag === "button");
    await check(ui, () => read.onclick());
  } finally { ui?.close(); globalThis.fetch = previous; }
}
const alert = ui => ui.find(node => node.class === "dialog-error").textContent;

test("an import explains a busy server, a large source and a timeout, and passes on an ended sign-in", async () => {
  for (const [status, code, key] of [[429, "rate_limited", "rate_limited"], [503, "unavailable", "unavailable"], [413, "too_large", "importTooLarge"], [400, "invalid", "importFailed"]])
    await serverText(() => Response.json({ code }, { status }), async (ui, read) => {
      await read(); assert.equal(alert(ui), t(key));
    });
  let ended = 0;
  await serverText(() => new Response(null, { status: 401 }), async (ui, read) => {
    await read(); assert.equal(ended, 1); assert.equal(alert(ui), "");
  }, { signedOut: () => { ended++; } });
});

test("reading says so until it succeeds or fails", async () => {
  for (const status of [200, 503]) {
    let answer;
    await serverText(() => new Promise(resolve => { answer = resolve; }), async (ui, read) => {
      const shown = () => ui.find(node => node.role === "status" && node.textContent === t("importReading"));
      const reading = read(); await settle();
      assert.ok(shown());
      assert.equal(ui.find(node => node.textContent === t("cancel")).disabled, false);
      answer(Response.json(status === 200 ? { items: [{ name: "Carrots" }] } : { code: "unavailable" }, { status }));
      await reading;
      assert.equal(shown(), undefined);
    });
  }
});

test("the same text file can be read again after it was corrected", async () => {
  const ui = fixture(), input = ui.find(node => node.id === "import-markdown-file");
  for (const text of ["Carrots", "Apples"]) {
    input.value = "list.md"; input.files = [new File([text], "list.md")];
    await input.listeners.get("change")();
    assert.equal(input.value, "");
    assert.match(ui.review().textContent, new RegExp(text));
    await ui.click(t("importBack"));
  }
});
