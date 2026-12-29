import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { readFileSync } from "node:fs";
import { occasionPacksDialog } from "../src/occasion-packs-dialog.mjs";
import { ShoppingChoices } from "../src/shopping.mjs";
globalThis.crypto ??= webcrypto;
const dictionary = JSON.parse(readFileSync(new URL("../locales/en.json", import.meta.url)));
const t = (key, values = {}) => dictionary[key]?.replace(/\{([a-z]+)\}/g, (_, name) => values[name]) ?? key;
const page = { activeElement: null };
function el(tag, attributes = {}, ...children) {
  return { tag, ...attributes, children: children.flat(Infinity).filter(child => child != null), ownerDocument: page,
    focus() { page.activeElement = this; },
    get textContent() { return this.children.map(child => typeof child === "string" ? child : child.textContent).join(""); },
    set textContent(value) { this.children = [String(value)]; },
    append(...items) { this.children.push(...items.flat(Infinity).filter(child => child != null)); },
    replaceChildren(...items) { this.children = []; this.append(...items); } };
}
const descendants = node => node.children.flatMap(child => typeof child === "object" ? [child, ...descendants(child)] : []);
const template = { id: "picnic", name: "Picnic", items: [{ id: "milk", name: "Milk", amount: 2, unit: "LITRE", note: "Cold", store: "Market", category: "DAIRY" }] };
function fixture(packs = []) {
  let root, cancel, refresh, closed = false, success = true;
  const data = new Map(), choices = new ShoppingChoices({ getItem: key => data.get(key) ?? null, setItem: (key, value) => data.set(key, value) }, "alice:list");
  choices.write(value => ({ ...value, packs: structuredClone(packs) }));
  const p = { rows: {}, aliases: {}, tombstones: {}, preferences: {} }, sent = [];
  const button = (name, onclick, className, attributes) => el("button", { onclick, ...attributes }, name);
  occasionPacksDialog({ el, button, t, choices, projection: () => p, act: fn => fn(),
    add: async items => { sent.push(structuredClone(items)); return success; },
    closeDialog: () => closed = true, openDialog: (content, cleanup, update, escape) => { root = content; refresh = update; cancel = escape; } });
  const find = predicate => descendants(root).find(predicate);
  return { p, choices, sent, find, root: () => root, cancel: () => cancel(), refresh: () => refresh(), closed: () => closed,
    fail: () => success = false, succeed: () => success = true,
    click: text => { const node = find(node => node.tag === "button" && node.textContent === text); assert.ok(node, text); return node.onclick(); },
    input: (label, value) => { const input = find(node => node.tag === "label" && node.children[0] === t(label)).children.find(node => node.tag === "input"); input.value = value; input.oninput({ target: input }); } };
}
test("empty creation, item editing and deletion never change shopping rows", async () => {
  const ui = fixture();
  ui.click(t("pack_new")); ui.input("pack_name", "Visitors"); ui.click(t("pack_add_item"));
  ui.input("pack_item_name", "Bread"); ui.input("pack_quantity", "2"); ui.input("pack_note", "Sliced"); ui.input("pack_store", "Market");
  ui.click(t("pack_save")); await ui.click(t("pack_save"));
  const saved = ui.choices.read().packs[0]; assert.equal(saved.name, "Visitors"); assert.equal(saved.items[0].note, "Sliced");
  assert.deepEqual(ui.p.rows, {});
  ui.click(t("pack_delete")); await ui.click(t("confirm")); assert.deepEqual(ui.choices.read().packs, []); assert.deepEqual(ui.p.rows, {});
});
test("review edits affect this use only and a failed add retains the review for retry", async () => {
  const ui = fixture([template]);
  ui.click(t("pack_use")); ui.click(t("pack_quantity")); ui.input("pack_quantity", "5"); ui.click(t("pack_save"));
  ui.fail(); await ui.click(t("pack_add_selected"));
  assert.match(ui.root().textContent, /Your review is kept/);
  assert.equal(ui.sent[0][0].quantity, "5.0"); assert.deepEqual(ui.choices.read().packs, [template]);
  ui.succeed(); await ui.click(t("pack_add_selected")); assert.equal(ui.sent[1][0].quantity, "5.0");
  assert.deepEqual(ui.choices.read().packs, [template]);
});
test("checked current-list rows are labelled already on list and review dismissal writes nothing", () => {
  const ui = fixture([template]);
  ui.p.rows.milk = { id: "milk", facts: { name: "Milk", key: "milk", checked: true } };
  ui.click(t("pack_use"));
  assert.match(ui.root().textContent, /Already on this list/);
  assert.equal(ui.find(node => node.type === "checkbox").disabled, true);
  assert.equal(ui.cancel(), false); assert.equal(ui.closed(), false);
  ui.cancel(); assert.equal(ui.closed(), true); assert.deepEqual(ui.sent, []); assert.deepEqual(ui.choices.read().packs, [template]);
});

/** The focused control's text or label, once it is known to be on the current screen. */
function focused(ui) {
  const node = page.activeElement;
  assert.ok(ui.find(candidate => candidate === node), "focus stays inside the dialog");
  return node.tag === "input" ? ui.find(parent => parent.tag === "label" && parent.children.includes(node)).children[0] : node["aria-label"] ?? node.textContent;
}
test("each screen change moves the focus onto the new screen, and removing a row moves it to the next one", async () => {
  const items = ["Milk", "Bread", "Tea"].map(name => ({ ...template.items[0], id: name, name }));
  const ui = fixture([{ ...template, items }, { ...template, id: "trip", name: "Trip" }]);
  const press = async (name, expected) => { await ui.click(name); assert.equal(focused(ui), expected); };
  await press(t("pack_new"), t("pack_name"));
  await press(t("pack_cancel"), t("pack_title"));
  await press(t("pack_edit"), t("pack_title"));
  await press(t("pack_edit_item"), t("pack_item_name"));
  await press(t("pack_save"), t("pack_edit_named", { name: "Milk" }));
  await press(t("pack_add_item"), t("pack_item_name"));
  await press(t("pack_cancel"), t("pack_add_item"));
  const removals = () => descendants(ui.root()).filter(node => node.textContent === t("pack_remove_item") && node.tag === "button");
  await press(t("pack_remove_item"), t("pack_remove_item"));
  assert.equal(page.activeElement, removals()[0]);
  removals().at(-1).onclick(); assert.equal(page.activeElement, removals()[0]);
  await press(t("pack_remove_item"), t("pack_title"));
  await press(t("pack_save"), t("pack_title"));
  await press(t("pack_delete"), t("pack_cancel"));
  await press(t("confirm"), t("pack_delete_named", { name: "Picnic" }));
});
test("a change to the list keeps the field being typed in and marks what is now on the list", () => {
  const ui = fixture([template]);
  ui.click(t("pack_edit")); const name = ui.find(node => node.tag === "input" && node.value === "Picnic"); name.focus();
  ui.refresh(); assert.equal(ui.find(node => node === name), name); assert.equal(page.activeElement, name);
  ui.click(t("pack_edit_item")); const item = page.activeElement;
  ui.refresh(); assert.equal(ui.find(node => node === item), item);
  ui.cancel(); ui.cancel(); ui.click(t("pack_use"));
  ui.find(node => node.textContent === t("pack_cancel") && node.tag === "button").focus();
  ui.p.rows.milk = { id: "milk", facts: { name: "Milk", key: "milk" } };
  ui.refresh();
  assert.match(ui.root().textContent, /Already on this list/);
  assert.equal(focused(ui), t("pack_cancel"));
});
test("Escape goes one step back and asks before it discards a changed pack", () => {
  const ui = fixture([template]);
  ui.click(t("pack_edit")); ui.click(t("pack_edit_item")); ui.input("pack_note", "Warm");
  assert.equal(ui.cancel(), false);
  ui.input("pack_name", "Big picnic");
  ui.cancel(); assert.match(ui.root().textContent, /Discard your changes/);
  ui.cancel(); assert.ok(ui.find(node => node.tag === "input" && node.value === "Big picnic"));
  ui.cancel(); ui.click(t("confirm"));
  assert.match(ui.root().textContent, /Picnic/); assert.equal(ui.closed(), false);
  assert.deepEqual(ui.choices.read().packs, [template]);
  ui.cancel(); assert.equal(ui.closed(), true);
});
test("deleting a pack names it and its size, and Cancel keeps it", async () => {
  const other = { ...template, id: "trip", name: "Trip" }, ui = fixture([template, other]);
  ui.click(t("pack_delete"));
  assert.match(ui.root().textContent, /Delete Picnic\?Items in this pack: 1\./);
  ui.click(t("pack_cancel")); assert.deepEqual(ui.choices.read().packs, [template, other]);
  assert.equal(focused(ui), t("pack_delete_named", { name: "Picnic" }));
  ui.click(t("pack_delete")); await ui.click(t("confirm"));
  assert.deepEqual(ui.choices.read().packs, [other]);
});
test("a pack file can be chosen again after it was refused", async () => {
  const ui = fixture(), upload = ui.find(node => node.type === "file");
  for (const [text, count] of [["{", 0], [JSON.stringify({ formatVersion: 1, occasionPacks: [template] }), 1]]) {
    const target = { value: "packs.json", files: [{ size: text.length, text: async () => text }] };
    await upload.onchange({ target });
    assert.equal(target.value, ""); assert.equal(ui.choices.read().packs.length, count);
  }
});
