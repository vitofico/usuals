import test from "node:test";
import assert from "node:assert/strict";
import { accountDialogs } from "../src/account-dialogs.mjs";
import { requireThat } from "../src/wire.mjs";

function fixture(transport, { load = async () => {} } = {}) {
  let form, cleanup, cancel, generation = 1, loaded = 0;
  const left = [], notices = [], created = [], page = { activeElement: null, body: {} };
  const el = (tag, attributes = {}, ...children) => ({ tag, ...attributes, children: children.flat(Infinity).filter(Boolean),
    ownerDocument: page, isConnected: true, closest: () => null, focus() { page.activeElement = this; },
    setAttribute(name, value) { this[name] = value; }, removeAttribute(name) { delete this[name]; }, select() { this.selected = true; } });
  const button = (label, onclick, kind, attributes) => el("button", { onclick, label, ...attributes }, label);
  const forms = accountDialogs({ el, button, t: key => key, paragraph: key => el("p", {}, key), api: transport,
    openDialog: (content, dispose, _refresh, escape) => { cleanup?.(); form = content; cleanup = dispose; cancel = escape; },
    closeDialog: () => { const dispose = cleanup; cleanup = null; dispose?.(); },
    getGeneration: () => generation, getAccount: () => ({ csrfToken: "csrf" }),
    getDictionary: () => ({ currentPasswordWrong: "text", unauthenticated: "text", unavailable: "text", username_taken: "text", invalidUsername: "text" }),
    loadAccount: async () => { loaded++; await load(); }, leaveAccount: async reason => { left.push(reason); generation++; },
    showNewUser: async user => { created.push(user); }, clearNotice() { notices.length = 0; }, notice: (...values) => { notices.push(values); }, requireThat, date: String });
  const nodes = node => [node, ...(node.children ?? []).flatMap(child => typeof child === "object" ? nodes(child) : [])];
  return { ...forms, nodes: () => nodes(form), find: id => nodes(form).find(node => node.id === id),
    labelled: label => nodes(form).find(node => node.label === label), role: role => nodes(form).find(node => node.role === role),
    text: () => nodes(form).flatMap(node => (node.children ?? []).filter(child => typeof child === "string")).join(" "),
    submit: () => form.onsubmit({ preventDefault() {} }), close: () => cleanup?.(), escape: () => cancel(), open: () => !!cleanup,
    loaded: () => loaded, left, notices, created, page };
}

test("sign-in completes through the injected account lifecycle", async () => {
  const calls = [];
  // The server decides when a challenge ends: this device's clock may be hours ahead.
  const ui = fixture(async path => { calls.push(path); return { expiresAt: Date.now() - 1200000, csrfToken: "challenge" }; });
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
  assert.deepEqual(ui.left, [undefined]);
});

test("a username is sent without the space a phone keyboard adds", async () => {
  const bodies = [];
  const ui = fixture(async (path, options) => { if (options) bodies.push(options.body); return { csrfToken: "challenge", user: { username: "anna" }, setupToken: "secret" }; });
  ui.localAuthDialog();
  assert.equal(ui.find("local-username").autocapitalize, "none");
  ui.find("local-username").value = "Anna ";
  ui.find("local-password").value = " kept as typed ";
  await ui.submit();
  ui.localUserDialog();
  ui.find("create-username").value = " anna";
  ui.find("create-display-name").value = "Anna";
  await ui.submit();
  assert.deepEqual(bodies, [{ username: "Anna", password: " kept as typed " }, { username: "anna", displayName: "Anna" }]);
  assert.deepEqual(ui.created, [{ username: "anna" }]);
});

test("a typed password can be shown, keeps its value and is hidden again on submit", async () => {
  const ui = fixture(async () => { throw Object.assign(new Error(), { code: "unavailable" }); });
  ui.passwordDialog();
  const toggle = ui.labelled("showPassword"), current = ui.find("current-account-password"), next = ui.find("new-account-password");
  current.value = "old password"; next.value = "a new long password";
  toggle.onclick();
  assert.deepEqual([current.type, next.type, toggle["aria-pressed"]], ["text", "text", "true"]);
  await ui.submit();
  assert.deepEqual([current.type, next.type, toggle["aria-pressed"]], ["password", "password", "false"]);
  assert.equal(next.value, "a new long password");
});

test("a failure after a successful sign-in is explained and only loading is tried again", async () => {
  let broken = true;
  const calls = [];
  const ui = fixture(async path => { calls.push(path); return { csrfToken: "challenge" }; }, { load: async () => { if (broken) throw new Error("offline"); } });
  ui.localAuthDialog();
  ui.find("local-username").value = "alice";
  ui.find("local-password").value = "test-password";
  await ui.submit();
  assert.equal(ui.open(), false);
  const [[key, isError, , [label, retry]]] = ui.notices;
  assert.deepEqual([key, isError, label], ["serverUnavailable", true, "retry"]);
  broken = false;
  await retry();
  assert.deepEqual(ui.notices, []);
  assert.equal(ui.loaded(), 2);
  assert.equal(calls.filter(path => path === "/auth/local/login").length, 1);
});

test("a failed sign-in returns focus to its button, and an error about one field goes to that field", async () => {
  let ui;
  const fail = code => async () => { ui.page.activeElement = ui.page.body; throw Object.assign(new Error(), { code }); };
  ui = fixture(fail("unavailable"));
  ui.localAuthDialog();
  ui.find("local-username").value = "alice";
  ui.find("local-password").value = "test-password";
  const submit = ui.nodes().find(node => node.type === "submit");
  submit.focus();
  await ui.submit();
  assert.equal(ui.role("alert").textContent, "unavailable");
  assert.equal(ui.page.activeElement, submit);

  ui = fixture(fail("username_taken"));
  ui.localUserDialog();
  const username = ui.find("create-username");
  username.value = "taken"; ui.find("create-display-name").value = "Taken";
  await ui.submit();
  assert.equal(ui.page.activeElement, username);
  assert.equal(username["aria-describedby"], ui.role("alert").id);
});

test("a wrong current password is told apart from an ended sign-in", async () => {
  let signedIn = true;
  const refused = () => { throw Object.assign(new Error(), { code: "unauthenticated" }); };
  const ui = fixture(async path => path === "/api/me" && signedIn ? {} : refused());
  ui.passwordDialog();
  ui.find("current-account-password").value = "mistyped";
  ui.find("new-account-password").value = "a new long password";
  await ui.submit();
  assert.equal(ui.role("alert").textContent, "currentPasswordWrong");
  assert.deepEqual(ui.left, []);
  signedIn = false;
  await ui.submit();
  assert.deepEqual(ui.left, ["unauthenticated"]);
});

test("the one-use secret names its account and stays open until it is copied or closed", async t => {
  const copied = [];
  let allowed = false;
  Object.defineProperty(navigator, "clipboard", { configurable: true,
    value: { writeText: async text => { if (!allowed) throw new Error("denied"); copied.push(text); } } });
  t.after(() => { delete navigator.clipboard; });
  const ui = fixture(async () => {});
  const show = () => ui.secretDialog({ user: { username: "member" }, setupToken: "one-use", expiresAt: 1 });
  show();
  assert.match(ui.text(), /member/);
  assert.equal(ui.escape(), false);
  await ui.labelled("copyText").onclick();
  assert.equal(ui.find("one-use-secret").selected, true);
  assert.equal(ui.role("status").textContent, "copySelected");
  assert.equal(ui.escape(), false);
  assert.equal(ui.open(), true);
  allowed = true;
  await ui.labelled("copyText").onclick();
  assert.deepEqual(copied, ["one-use"]);
  assert.equal(ui.role("status").textContent, "textCopied");
  ui.escape();
  assert.equal(ui.open(), false);
  show();
  ui.labelled("close").onclick();
  assert.equal(ui.open(), false);
});
