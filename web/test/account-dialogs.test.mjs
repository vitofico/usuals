import test from "node:test";
import assert from "node:assert/strict";
import { accountDialogs } from "../src/account-dialogs.mjs";
import { requireThat } from "../src/wire.mjs";

function fixture(transport) {
  let form, cleanup, generation = 1, loaded = 0, left = 0;
  const el = (tag, attributes = {}, ...children) => ({ tag, ...attributes, children: children.flat(Infinity).filter(Boolean) });
  const button = (label, onclick) => el("button", { onclick }, label);
  const forms = accountDialogs({ el, button, t: key => key, paragraph: key => el("p", {}, key), api: transport,
    openDialog: (content, dispose) => { cleanup?.(); form = content; cleanup = dispose; }, closeDialog: () => { cleanup?.(); },
    getGeneration: () => generation, getAccount: () => ({ csrfToken: "csrf" }), getDictionary: () => ({}),
    loadAccount: async () => { loaded++; }, leaveAccount: async () => { left++; generation++; },
    render: async () => {}, clearNotice() {}, notice() {}, requireThat, date: String });
  const nodes = node => [node, ...(node.children ?? []).flatMap(child => typeof child === "object" ? nodes(child) : [])];
  return { ...forms, find: id => nodes(form).find(node => node.id === id),
    submit: () => form.onsubmit({ preventDefault() {} }), close: () => cleanup?.(),
    loaded: () => loaded, left: () => left };
}

test("sign-in completes through the injected account lifecycle", async () => {
  const calls = [];
  const ui = fixture(async path => { calls.push(path); return { expiresAt: Date.now() + 100000, csrfToken: "challenge" }; });
  ui.localAuthDialog();
  ui.find("local-username").value = "alice";
  ui.find("local-password").value = "test-password";
  await ui.submit();
  assert.deepEqual(calls, ["/auth/local/challenge", "/auth/local/login"]);
  assert.equal(ui.loaded(), 1);
  assert.equal(ui.find("local-password").value, "");
});

test("closing sign-in while challenge is pending ignores its late completion", async () => {
  let resolve;
  const calls = [];
  const ui = fixture(path => { calls.push(path); return new Promise(done => { resolve = done; }); });
  ui.localAuthDialog();
  ui.find("local-username").value = "alice";
  ui.find("local-password").value = "test-password";
  const pending = ui.submit();
  ui.close();
  resolve({ expiresAt: Date.now() + 100000, csrfToken: "challenge" });
  await pending;
  assert.deepEqual(calls, ["/auth/local/challenge"]);
  assert.equal(ui.loaded(), 0);
});

test("password change leaves the account only after successful response", async () => {
  const calls = [];
  const ui = fixture(async (path, options) => { calls.push({ path, options }); });
  ui.passwordDialog();
  ui.find("current-account-password").value = "old password";
  ui.find("new-account-password").value = "a new long password";
  await ui.submit();
  assert.equal(calls[0].path, "/auth/local/password");
  assert.equal(calls[0].options.body.newPassword, "a new long password");
  assert.equal(ui.left(), 1);
});
