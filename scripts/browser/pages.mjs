// Page chrome, account pages and slow or failing requests, on synthetic answers this file can hold back or refuse.
import assert from "node:assert/strict";

const phoneId = "00000000-0000-4000-8000-00000000abcd";
export async function pageJourney(browser, origin) {
  const checks = [], contexts = [];
  async function open(path = "/", { storage = {}, before = () => {}, config = {}, admin = true } = {}) {
    const state = { seq: 1, fail: new Map(), held: new Map(), sent: [], disabled: new Set(), rows: { milk: "Milk", bread: "Bread" }, name: "Weekly shop",
      members: [{ id: "me", name: "Me", role: "owner" }, { id: "bob", name: "Bob", role: "editor" }], role: "owner", errors: [], logged: [] };
    const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, reducedMotion: "reduce" });
    contexts.push(context);
    await context.addInitScript(values => { for (const [key, value] of Object.entries(values)) if (!localStorage.getItem(key)) localStorage.setItem(key, value); },
      { "usuals-tutorial-v2": "complete", ...storage });
    const page = await context.newPage();
    page.setDefaultTimeout(15000);
    page.on("pageerror", error => state.errors.push(error.message));
    page.on("console", message => { if (message.type() === "error" && !message.text().startsWith("Failed to load resource")) state.logged.push(message.text()); });
    // Holds every answer on this path until the returned function is called.
    state.hold = path => { let release; state.held.set(path, new Promise(resolve => { release = resolve; })); return () => { state.held.delete(path); release(); }; };
    const person = (id, name, more = {}) => ({ id, displayName: name, username: id, admin: false, issuer: "urn:usuals:local", disabled: state.disabled.has(id), ...more });
    const list = () => ({ id: "list", seq: state.seq, role: state.role, owner: state.members[0], members: state.members, archived: false, projection: {
      name: state.name, nameRevision: null, tombstones: {}, aliases: {}, preferences: {}, conflicts: {}, rejected: {}, purchases: {}, trips: {},
      rows: Object.fromEntries(Object.entries(state.rows).map(([id, name], position) => [id, { id, lifecycle: id, revisions: {}, facts: { key: name.toLowerCase(), name, checked: false, position, createdAt: 1 } }])) } });
    await page.route("**/*", async route => {
      const request = route.request(), url = new URL(request.url()), path = url.pathname;
      const json = (body, status = 200) => route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });
      if (request.method() !== "GET") state.sent.push({ path, body: request.postDataJSON() });
      await state.held.get(path);
      const failure = state.fail.get(path);
      if (failure === "network") return route.abort("failed");
      if (failure) return json({ code: failure }, 503);
      if (path === "/api/locale-inventory") return json([{ code: "en", nativeName: "English" }, { code: "de", nativeName: "Deutsch" }]);
      if (path === "/auth/config") return json({ enabled: true, localEnabled: true, oidcEnabled: false, directoryVisibility: "all", ...config });
      if (path === "/api/me") return json({ user: person("me", "Me", { admin }), csrfToken: "synthetic" });
      if (path === "/model-origins.json") return json({ origins: [] });
      if (path === "/v1/instance") return json({ ai: false, occasionPacks: true });
      if (path === "/api/connections") return json({ connections: ["1111", "2222"].map(end => ({ id: phoneId.slice(0, -4) + end, expiresAt: 1900000000000 })) });
      if (path === "/api/sessions") return json({ sessions: [{ id: "s1", createdAt: 1, expiresAt: 1900000000000, current: true }, { id: "s2", createdAt: 86400000, expiresAt: 1900000000000 }] });
      if (path === "/api/connect/offers") return json({ id: phoneId });
      if (path.startsWith("/api/connect/offers/")) return json({ ticket: null });
      if (path === "/api/connect/" + phoneId) return json({ fingerprint: "a".repeat(64) });
      if (path === "/api/people") return json({ people: [] });
      if (path === "/api/admin/users") return json(url.searchParams.has("after") ? { users: [person("cleo", "Cleo"), person("dan", "Dan")], next: null }
        : { users: [person("me", "Me", { admin: true }), person("anna", "Anna"), person("ben", "Anna")], next: "ben" });
      if (path.startsWith("/api/admin/users/") && request.method() === "POST") {
        const id = path.split("/")[4];
        if (request.postDataJSON()?.disabled) state.disabled.add(id); else state.disabled.delete(id);
        return json(person(id, id === "anna" ? "Anna" : "Cleo"));
      }
      if (path === "/api/lists/list/invitations") return json({ invitations: [{ id: "i1", email: "cara@example.org", state: "pending", delivery: "sent", resendAt: 1, senderId: "me" }] });
      if (path === "/api/invitations/current") return json({ state: "none" });
      if (path.startsWith("/api/lists/list/members/")) { state.members = state.members.slice(0, 1); state.seq++; return route.fulfill({ status: 204 }); }
      if (path === "/api/lists/changes") {
        await new Promise(resolve => setTimeout(resolve, 80));
        const cursor = url.searchParams.get("cursor");
        return json({ cursor: String(state.seq), reset: !cursor, hasMore: false, lists: cursor === String(state.seq) ? [] : [list()], removed: [] });
      }
      if (path.endsWith("/intents")) {
        const operations = request.postDataJSON().intents;
        for (const { kind, payload } of operations) {
          if (kind === "capture") state.rows[payload.proposedId] = payload.name;
          if (kind === "list_name") state.name = payload.name;
        }
        state.seq++;
        return json({ list: list(), results: operations.map(({ id }) => ({ id, outcome: "applied" })) });
      }
      return route.continue();
    });
    before(state);
    await page.goto(origin + path);
    return { page, state, dialog: page.locator("dialog"),
      button: (name, exact = true) => page.getByRole("button", { name, exact }),
      focused: () => page.evaluate(() => document.activeElement.id || document.activeElement.textContent) };
  }
  const waitText = (locator, text) => locator.filter({ hasText: text }).first().waitFor();
  const clean = ({ state }) => assert.deepEqual(state.errors, []);
  const done = async (ui, check) => { clean(ui); await ui.page.context().close(); checks.push(check); };
  try {
    {
      // The start screen, a stalled start and its language.
      let release;
      const ui = await open("/", { before: state => { release = state.hold("/api/locale-inventory"); } });
      assert.ok(await ui.page.locator("#content .loading-appearance").isVisible());
      release();
      await ui.page.locator("#check-milk").waitFor();
      await done(ui, "loading shows before the first answer arrives");
      const german = await open("/", { storage: { "usuals-language": "de" }, before: state => { state.fail.set("/auth/config", "network"); } });
      await waitText(german.page.locator("#content"), "Usuals konnte nicht gestartet werden");
      assert.ok(german.state.logged.length, "the cause of a failed start is logged");
      german.state.fail.clear();
      await german.button("Erneut versuchen").click();
      await german.page.locator("#check-milk").waitFor();
      await done(german, "a failed start is explained in the chosen language");
      const stalled = await open("/", { before: state => { state.hold("/api/locale-inventory"); } });
      await stalled.button("Retry").waitFor({ timeout: 20000 });
      await done(stalled, "a stalled start ends in Retry");
      const phone = await open("/?connect=" + phoneId, { storage: { "usuals-tutorial-v2": "" } });
      await phone.button("Approve phone").waitFor();
      assert.equal(await phone.dialog.evaluate(node => node.open), false);
      await done(phone, "the tour stays away from a phone sign-in request");
    }
    {
      let release;
      const ui = await open("/", { before: state => { release = state.hold("/api/lists/changes"); } }), { page, state } = ui;
      await page.locator(".list-sync").waitFor();
      assert.match(await page.locator(".list-sync").getAttribute("aria-label"), /Updating…/);
      release();
      await page.locator("#check-milk").waitFor();
      await page.waitForFunction(() => document.querySelector(".list-sync").getAttribute("aria-label").includes("Up to date"));
      checks.push("nothing is called up to date before the first list arrives");

      // Someone types while the list changes.
      const field = page.locator("#capture-name");
      await field.pressSequentially("oat milk");
      await page.evaluate(() => { const input = document.getElementById("capture-name"); input.setSelectionRange(3, 3); window.blurs = 0; input.addEventListener("blur", () => window.blurs++); });
      for (const name of ["Apples", "Pears", "Rice"]) { state.rows[name] = name; state.seq++; await page.locator("#check-" + name).waitFor(); }
      assert.deepEqual(await page.evaluate(() => [window.blurs, document.activeElement.id, document.activeElement.selectionStart]), [0, "capture-name", 3]);
      checks.push("the capture field keeps focus and caret through three live updates");

      // A second action waits for the first.
      const releaseAdd = state.hold("/api/lists/list/intents");
      await field.press("Enter");
      await field.fill("eggs"); await field.press("Enter");
      await page.locator("#list-menu-button").click(); await ui.button("Rename list").click();
      await page.locator("#list-name").fill("   "); await ui.button("Save changes").click();
      await waitText(ui.dialog.getByRole("alert"), "Enter a name for the list.");
      assert.equal(await ui.focused(), "list-name");
      await page.locator("#list-name").fill("Big shop"); await ui.button("Save changes").click();
      releaseAdd();
      await page.waitForFunction(() => !document.querySelector("dialog").open);
      assert.deepEqual(state.sent.flatMap(({ body }) => body.intents.map(({ kind, payload }) => [kind, payload.name])), [["capture", "oat milk"], ["capture", "eggs"], ["list_name", "Big shop"]]);
      await page.waitForFunction(() => document.title === "Big shop · Usuals");
      checks.push("actions confirmed during a slow request run once and in order");

      // Failed saves keep the dialog, the text and the focus.
      state.fail.set("/api/lists/list/intents", "network");
      await page.locator("#list-menu-button").click(); await ui.button("Rename list").click();
      await page.locator("#list-name").fill("Lost name"); await ui.button("Save changes").focus(); await page.keyboard.press("Enter");
      await waitText(ui.dialog.getByRole("alert"), "The server is unavailable");
      assert.deepEqual([await page.locator("#list-name").inputValue(), await ui.focused()], ["Lost name", "Save changes"]);
      await page.keyboard.press("Escape");
      await page.locator("#item-edit-milk").click(); await page.locator("#edit-name").fill("Whole milk");
      await ui.button("Save changes").focus(); await page.keyboard.press("Enter");
      await waitText(ui.dialog.getByRole("alert"), "The server is unavailable");
      assert.equal(await ui.focused(), "Save changes");
      state.fail.set("/api/lists/list", "network");
      await page.keyboard.press("Escape");
      await page.locator("#list-menu-button").click(); await ui.button("Delete list").click(); await ui.dialog.getByRole("button", { name: "Confirm" }).click();
      await waitText(page.locator("#notice"), "The server is unavailable");
      await page.locator("#notice").waitFor({ state: "hidden" });
      assert.ok(state.logged.length >= 3);
      checks.push("failed saves stay open with focus, and a connection error leaves once reads work");
      state.fail.clear();

      // Titles, history and the skip link.
      await page.locator("#preferences").click(); await ui.dialog.getByRole("button", { name: /^What’s new/ }).click();
      await page.locator("#whats-new-heading").waitFor();
      assert.equal(await page.title(), "What’s new · Usuals");
      await page.locator(".skip-link").focus(); await page.keyboard.press("Enter");
      assert.equal(await ui.focused(), "main");
      assert.ok(await page.locator("#whats-new-heading").isVisible());
      await page.goBack();
      await page.locator("#check-milk").waitFor();
      assert.equal(await page.title(), "Big shop · Usuals");
      checks.push("What's new has its own title and history entry");
      await page.locator("#preferences").click(); await ui.dialog.getByRole("button", { name: /^Language/ }).click();
      assert.deepEqual(await page.locator(".locale-options button").evaluateAll(nodes => nodes.map(node => [node.lang, node.getAttribute("aria-pressed")])), [["en", "true"], ["de", "false"]]);
      await ui.button("Deutsch").click();
      await page.waitForFunction(() => document.documentElement.lang === "de");
      assert.equal(await page.locator('[data-view="admin"] .nav-icon').count(), 1);
      await done(ui, "the language picker marks the current language and keeps the People icon");
    }
    {
      let release;
      const ui = await open("/", { before: state => { release = state.hold("/api/connections"); state.fail.set("/api/connections", "network"); } }), { page, state } = ui;
      await page.locator("#check-milk").waitFor();
      await page.locator('[data-view="account"]').click();
      await page.locator("#content .loading-appearance").waitFor();
      assert.equal(await page.locator("#check-milk").count(), 0);
      assert.equal(await page.title(), "Account · Usuals");
      release();
      const phones = page.locator("#account-phones");
      await waitText(phones.getByRole("alert"), "The server is unavailable");
      assert.doesNotMatch(await phones.innerText(), /No phones|\d/);
      assert.equal(await page.locator("#account-sessions .count").innerText(), "2");
      state.fail.clear();
      await phones.getByRole("button", { name: "Try again" }).click();
      await page.locator("#disconnect-" + phoneId.slice(0, -4) + "2222").waitFor();
      checks.push("Account shows loading, then an error with Retry for the part that failed");
      await page.locator("#account-sessions summary").click();
      const names = await page.locator("#account-panel button").evaluateAll(nodes => nodes.map(node => node.getAttribute("aria-label") ?? node.textContent));
      assert.equal(new Set(names).size, names.length, names.join());
      await ui.button("Disconnect: Phone ending 2222").focus(); await page.keyboard.press("Enter");
      await waitText(ui.dialog.locator("h2"), "2222");
      await ui.dialog.getByRole("button", { name: "Confirm" }).click();
      await page.waitForFunction(() => !document.querySelector("dialog").open && document.activeElement.id.endsWith("2222"));
      await ui.button("Revoke: Started", false).click();
      await waitText(ui.dialog.locator("h2"), "Revoke this session?");
      assert.match(await ui.dialog.innerText(), /Started/);
      await page.keyboard.press("Escape");

      // The phone offer recovers from one failed poll.
      state.fail.set("/api/connect/offers/" + phoneId, "network");
      await page.locator("#connect-phone").click();
      await waitText(ui.dialog.locator('[role="status"]'), "Connection interrupted");
      state.fail.clear();
      await waitText(ui.dialog.locator('[role="status"]'), "Waiting for your phone");
      await page.keyboard.press("Escape");
      checks.push("account actions name their target, keep focus, and the phone offer recovers");

      state.fail.set("/api/admin/users", "network");
      await page.locator('[data-view="admin"]').click();
      await page.locator("#retry-people").waitFor();
      assert.equal(await page.locator("#account-panel").count(), 0);
      state.fail.clear();
      await page.locator("#retry-people").click();
      await page.locator("#more-people").click();
      await page.locator("#person-cleo").waitFor();
      assert.equal(await ui.focused(), "person-cleo");
      await page.locator("#disable-cleo").focus(); await page.keyboard.press("Enter");
      await waitText(ui.dialog.locator("h2"), "Disable Cleo (cleo)?");
      await ui.dialog.getByRole("button", { name: "Confirm" }).click();
      await ui.button("Enable: Cleo (cleo)").waitFor();
      assert.equal(await ui.focused(), "disable-cleo");
      assert.equal(await page.locator(".account-row").count(), 5);
      const people = await page.locator("#people-panel button").evaluateAll(nodes => nodes.map(node => node.getAttribute("aria-label") ?? node.textContent));
      assert.equal(new Set(people).size, people.length, people.join());
      await done(ui, "People keeps loaded pages and focus after an action");
    }
    for (const emailInvitations of [false, true]) {
      const ui = await open("/", { config: { emailInvitations } }), { page, state } = ui;
      await page.locator("#check-milk").waitFor();
      await page.locator("#list-menu-button").click(); await ui.button("Share").click();
      if (emailInvitations) {
        await ui.button("Resend: cara@example.org").waitFor();
        await ui.button("Cancel invitation: cara@example.org").waitFor();
        state.fail.set("/api/lists/list/invitations", "network");
        await waitText(ui.dialog.locator(".dialog-error"), "The server is unavailable");
        state.fail.clear();
        await page.waitForFunction(() => [...document.querySelectorAll("dialog .dialog-error")].every(node => !node.textContent));
      }
      await ui.button("Remove Bob").click();
      await waitText(ui.dialog.locator("h2"), "Remove Bob?");
      await ui.button("Cancel").click();
      await ui.button("Remove Bob").waitFor();
      assert.deepEqual(state.sent, []);
      await ui.button("Remove Bob").click(); await ui.button("Confirm").click();
      await page.waitForFunction(() => document.querySelector("dialog").open && !document.querySelector("dialog").textContent.includes("Bob"));
      assert.equal(state.sent.length, 1);
      clean(ui); await page.context().close();
      const member = await open("/", { config: { emailInvitations }, before: state => { state.role = "editor"; state.members = [{ id: "bob", name: "Bob", role: "owner" }, { id: "me", name: "Me", role: "editor" }]; } });
      await member.page.locator("#check-milk").waitFor();
      await member.page.locator("#list-menu-button").click(); await member.button("Share").click();
      await member.button("Leave list").click();
      await waitText(member.dialog.locator("h2"), "Leave Weekly shop?");
      await member.button("Cancel").click();
      await member.button("Leave list").waitFor();
      assert.deepEqual(member.state.sent, []);
      await done(member, `${emailInvitations ? "email" : "account"} sharing asks before removing or leaving, and Cancel goes back`);
    }
  } catch (error) {
    error.message = `after "${checks.at(-1)}": ${error.message}`;
    throw error;
  } finally { for (const context of contexts) await context.close(); }
  return checks;
}
