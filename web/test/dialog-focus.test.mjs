import test from "node:test";
import assert from "node:assert/strict";
import { DialogFocus, DialogCancellation, keepFocus, markInvalid } from "../src/dialog-focus.mjs";

function control(overrides = {}) {
  return { isConnected: true, disabled: false, hidden: false, calls: [],
    focus(options) { this.calls.push(options); }, ...overrides };
}

test("closing a nested preferences dialog returns to the original page trigger", () => {
  const focus = new DialogFocus(), preferences = control(), appearance = control();
  focus.remember({ nested: false, activeElement: preferences });
  focus.remember({ nested: true, activeElement: appearance });
  focus.restore(control());
  assert.deepEqual(preferences.calls, [{ preventScroll: true }]);
  assert.deepEqual(appearance.calls, []);
  assert.equal(focus.opener, null);
});

test("a feed refresh removing the trigger returns focus to the live capture field", () => {
  const focus = new DialogFocus(), trigger = control(), capture = control();
  focus.remember({ nested: false, activeElement: trigger });
  trigger.isConnected = false;
  focus.restore(capture);
  assert.deepEqual(trigger.calls, []);
  assert.deepEqual(capture.calls, [{ preventScroll: true }]);
});

test("disabled or hidden triggers use the fallback without moving focus to unavailable controls", () => {
  for (const unavailable of [{ disabled: true }, { hidden: true }]) {
    const focus = new DialogFocus(), trigger = control(unavailable), fallback = control();
    focus.remember({ nested: false, activeElement: trigger });
    focus.restore(fallback);
    assert.equal(trigger.calls.length, 0);
    assert.equal(fallback.calls.length, 1);
  }
  const focus = new DialogFocus();
  assert.doesNotThrow(() => focus.restore(null));
});


test("Escape from a remove confirmation returns the same editor and drafts, then clears its handler", () => {
  const cancel = new DialogCancellation();
  const editor = { name: "Oat milk", note: "Unsaved draft", open: false };
  let closed = 0;
  cancel.set(() => { editor.open = true; });
  cancel.invoke(() => { closed++; });
  assert.deepEqual(editor, { name: "Oat milk", note: "Unsaved draft", open: true });
  assert.equal(closed, 0);
  cancel.invoke(() => { editor.open = false; closed++; });
  assert.equal(editor.open, false);
  assert.equal(closed, 1);
});

test("closing or replacing a dialog cannot leak its cancellation action", () => {
  const cancel = new DialogCancellation();
  let stale = 0, current = 0, fallback = 0;
  cancel.set(() => { stale++; });
  cancel.clear();
  cancel.invoke(() => { fallback++; });
  cancel.set(() => {
    current++;
    cancel.set(() => { current++; });
  });
  cancel.invoke(() => { fallback++; });
  cancel.invoke(() => { fallback++; });
  assert.equal(stale, 0);
  assert.equal(current, 2);
  assert.equal(fallback, 1);
});

test("a refreshed Edit trigger is used only on the list where the dialog opened", () => {
  for (const scope of ["home", "party"]) {
    const focus = new DialogFocus(), replacement = control(), fallback = control();
    const trigger = control({ id: "edit-milk", ownerDocument: { getElementById: () => replacement } });
    focus.remember({ nested: false, activeElement: trigger, scope: "home" });
    trigger.isConnected = false;
    focus.restore(fallback, scope);
    assert.equal(replacement.calls.length, Number(scope === "home"));
    assert.equal(fallback.calls.length, Number(scope !== "home"));
  }
});

test("Escape cannot bypass a busy dialog that refused dismissal", () => {
  let busy = true, closed = false;
  const cancel = new DialogCancellation();
  cancel.set(() => !busy);
  const close = () => { closed = true; };
  cancel.invoke(close);
  cancel.invoke(close);
  assert.equal(closed, false);
  busy = false;
  cancel.invoke(close);
  cancel.invoke(close);
  assert.equal(closed, true);
});

test("a control disabled while saving gets focus back, unless focus moved on or the control is gone", () => {
  const body = {}, page = { body, activeElement: null }, form = { ownerDocument: page };
  const save = control(), other = control();
  for (const [now, connected, returned] of [[body, true, 1], [null, true, 1], [other, true, 0], [body, false, 0]]) {
    Object.assign(save, { calls: [], isConnected: true });
    page.activeElement = save;
    const restore = keepFocus(form);
    page.activeElement = now;
    save.isConnected = connected;
    restore();
    assert.equal(save.calls.length, returned);
  }
});

test("an invalid field is reached inside its closed section, and the next attempt clears its mark", () => {
  const attributes = () => ({ values: {}, setAttribute(name, value) { this.values[name] = value; }, removeAttribute(name) { delete this.values[name]; } });
  const section = attributes(), error = { id: "" };
  const name = control({ ...attributes(), closest: () => null }), repeat = control({ ...attributes(), closest: () => section });
  markInvalid([name, repeat], error, repeat);
  assert.deepEqual(repeat.values, { "aria-invalid": "true", "aria-describedby": error.id });
  assert.ok(error.id);
  assert.deepEqual(section.values, { open: "" });
  assert.equal(repeat.calls.length, 1);
  markInvalid([name, repeat], error);
  assert.deepEqual([name.values, repeat.values], [{}, {}]);
});
