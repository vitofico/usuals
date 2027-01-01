// Page chrome, account pages and slow or failing requests, on synthetic answers this file can hold back or refuse.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";

const phoneId = "00000000-0000-4000-8000-00000000abcd";
export async function pageJourney(browser, origin) {
  const checks = [], contexts = [];
  async function open(path = "/", { storage = {}, before = () => {}, config = {}, admin = true } = {}) {
    const state = { seq: 1, reads: 0, fail: new Map(), held: new Map(), sent: [], disabled: new Set(), others: [], refused: null, rows: { milk: "Milk", bread: "Bread" }, facts: {}, ai: false, name: "Weekly shop",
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
      rows: Object.fromEntries(Object.entries(state.rows).map(([id, name], position) => [id, { id, lifecycle: id, revisions: {}, facts: { key: name.toLowerCase(), name, checked: false, position, createdAt: 1, ...state.facts[id] } }])) } });
    await page.route("**/*", async route => {
      const request = route.request(), url = new URL(request.url()), path = url.pathname;
      const json = (body, status = 200) => route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });
      if (request.method() !== "GET") state.sent.push({ path, body: request.postDataJSON() });
      if (path === "/api/lists/changes") state.reads++;
      await state.held.get(path);
      const failure = state.fail.get(path);
      if (failure === "network") return route.abort("failed");
      if (failure) return json({ code: failure }, 503);
      if (path === "/api/locale-inventory") return json([{ code: "en", nativeName: "English" }, { code: "de", nativeName: "Deutsch" }]);
      if (path === "/auth/config") return json({ enabled: true, localEnabled: true, oidcEnabled: false, directoryVisibility: "all", ...config });
      if (path === "/api/me") return json({ user: person("me", "Me", { admin }), csrfToken: "synthetic" });
      if (path === "/model-origins.json") return json({ origins: [] });
      if (path === "/v1/instance") return json({ ai: state.ai, occasionPacks: true });
      if (path === "/auth/logout") return route.fulfill({ status: 204 });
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
        const cursor = url.searchParams.get("cursor"), fresh = [list(), ...state.others].filter(({ seq }) => seq > Number(cursor));
        return json({ cursor: String(Math.max(state.seq, ...state.others.map(({ seq }) => seq))), reset: !cursor, hasMore: false, lists: state.gone ? [] : fresh, removed: state.gone ? [{ id: "list", seq: state.seq }] : [] });
      }
      if (path.endsWith("/intents")) {
        const operations = request.postDataJSON().intents;
        for (const { kind, payload } of operations) {
          if (kind === "capture") state.rows[payload.proposedId] = payload.name;
          if (kind === "list_name") state.name = payload.name;
          if (kind === "check" && payload.target !== state.refused) state.facts[payload.target] = { ...state.facts[payload.target], checked: payload.checked };
        }
        state.seq++;
        return json({ list: list(), results: operations.map(({ id, kind, payload }) => ({ id,
          outcome: kind === "delete" ? "conflict" : kind === "check" && payload.target === state.refused ? "rejected" : "applied" })) });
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
      const other = { id: "other", seq: 1, role: "owner", archived: false, projection: { name: "Zoo", rows: {}, tombstones: {}, aliases: {} } };
      const ui = await open("/?list=list", {
        storage: { "usuals-notifications-v1:me": JSON.stringify({ enabled: true, itemsAdded: true, shopsFinished: true, since: 0 }) },
        before: state => { other.members = state.members; other.owner = state.members[0]; state.others = [other]; },
      });
      const { page } = ui;
      await page.locator("#check-milk").waitFor();
      await page.setViewportSize({ width: 390, height: 900 });
      const name = "<b>Tea</b> " + "x".repeat(36);
      other.projection.seen = { tea: { id: "tea", kind: "capture", payload: { name } } };
      other.activity = [{ id: createHash("sha256").update("tea").digest("base64url"), kind: "items_added", at: Date.now(), count: 1 }];
      other.seq++;
      const notice = page.locator("#activity-notice");
      await waitText(notice, "Added " + name + ".");
      assert.equal(await notice.locator("b").count(), 0);
      assert.equal(await notice.evaluate(node => node.scrollWidth <= node.clientWidth), true);
      await notice.getByRole("button", { name: "Dismiss" }).click();
      await notice.waitFor({ state: "hidden" });
      await done(ui, "item previews render as plain text, wrap on a phone and can be dismissed");
    }
    {
      // Ticks in a row, and a change in another list.
      const other = { id: "other", seq: 1, role: "owner", owner: { id: "me", name: "Me" }, members: [{ id: "me", name: "Me", role: "owner" }], archived: false,
        projection: { name: "Zoo", rows: {}, tombstones: {}, aliases: {} } };
      const ui = await open("/?list=list", { before: state => { Object.assign(state.rows, { eggs: "Eggs", tea: "Tea" }); state.others = [other]; } }), { page, state } = ui;
      const intents = "/api/lists/list/intents", box = id => page.locator("#check-" + id);
      await box("tea").waitFor();
      const release = state.hold(intents);
      for (const id of ["milk", "bread", "eggs"]) await box(id).click();
      state.refused = "eggs";
      release();
      await page.locator("#failed-eggs").waitFor();
      assert.deepEqual(state.sent.map(({ body }) => body.intents.map(({ payload }) => payload.target)), [["milk"], ["bread", "eggs"]]);
      assert.equal(await page.locator("#picked-summary").textContent(), "Picked up (2)");
      assert.equal(await page.locator('[id^="failed-"]').count(), 1);
      assert.equal(await page.locator("#announcement").textContent(), "Eggs: the check could not be saved. Try again.");
      state.refused = null; state.fail.set(intents, "network");
      await page.evaluate(() => { for (const id of ["eggs", "tea"]) document.getElementById("check-" + id).click(); });
      await page.locator("#failed-tea").waitFor();
      assert.equal(await page.locator('[id^="failed-"]').count(), 2);
      assert.equal(await box("tea").isEnabled(), true);
      state.fail.clear();
      for (const id of ["eggs", "tea"]) await box(id).click();
      await waitText(page.locator("#picked-summary"), "Picked up (4)");
      checks.push("ticks made during a request leave together, and each keeps its own result");

      const settle = async () => { const reads = state.reads; while (state.reads < reads + 3) await page.waitForTimeout(20); };
      const change = async (changes, name = "Zoo") => {
        Object.assign(other, changes, { seq: Math.max(state.seq, other.seq) + 1 }); other.projection = { ...other.projection, name }; await settle();
      };
      await settle();
      await page.evaluate(() => { window.kept = document.getElementById("check-milk"); });
      await change({});
      assert.equal(await page.evaluate(() => window.kept.isConnected), true);
      await change({ archived: true });
      await page.locator("#archived-summary").waitFor();
      await change({}, "Aquarium"); await page.locator("#archived-summary").click();
      await waitText(page.locator(".archived"), "Aquarium");
      state.seq = other.seq + 1; state.rows.salt = "Salt";
      await box("salt").waitFor();
      await done(ui, "a change in another list leaves the shown rows in place, and one that shows here is drawn");
    }
    {
      // Lists that cannot be read, and a feature check that fails once.
      const ui = await open("/", { before: state => { state.fail.set("/api/lists/changes", "network"); state.fail.set("/v1/instance", "network"); } }), { page, state } = ui;
      const again = page.locator("#content").getByRole("button", { name: "Try again" });
      await waitText(page.locator("#content").getByRole("alert"), "The server is unavailable");
      const release = state.hold("/api/lists/changes");
      await again.focus(); await page.keyboard.press("Enter");
      await page.locator("#content .loading-appearance").waitFor();
      assert.equal(await ui.focused(), await page.locator("#content h1").textContent());
      state.fail.delete("/api/lists/changes"); release();
      await page.locator("#check-milk").waitFor();
      assert.equal(await ui.focused(), "list-switcher");
      state.fail.set("/api/lists/changes", "network");
      const reads = state.reads;
      await page.locator('.list-sync[data-sync-state="offline"]').waitFor();
      await page.locator("#list-sync").click(); await waitText(ui.dialog, "Offline, retrying");
      // The pause after three failures lasts at least four seconds, so an answer within two is the button's doing.
      while (state.reads < reads + 4) await page.waitForTimeout(50);
      await page.locator("#sync-retry").waitFor();
      state.fail.delete("/api/lists/changes");
      await page.locator("#sync-retry").focus(); await page.keyboard.press("Enter");
      await ui.dialog.filter({ hasText: "Up to date" }).waitFor({ timeout: 2000 });
      assert.equal(await page.locator("#sync-retry").isVisible(), false);
      assert.equal(await ui.focused(), "Close");
      await page.keyboard.press("Escape");
      checks.push("lists that cannot be read say so, and Try again reads at once");
      const openImport = async () => { await page.locator("#list-menu-button").click(); await ui.button("Import list or recipe").click(); };
      await openImport(); await waitText(page.locator("#notice"), "The server is unavailable");
      state.fail.clear(); state.ai = true;
      await openImport(); await ui.button("Recipe text").first().waitFor();
      await done(ui, "a failed feature check is repeated when import opens");
    }
    {
      const favorites = ["Rice", "Salt", "Oil"].map(name => ({ key: name.toLowerCase(), name, quantity: null, unit: null, gtin: null, store: null }));
      const ui = await open("/", { storage: { "usuals-shopping-v1:me:list": JSON.stringify({ favorites, muted: [] }) },
        before: state => { state.facts.bread = { store: "Market" }; } }), { page, state } = ui, field = page.locator("#capture-name");
      const intents = "/api/lists/list/intents", said = page.locator("#announcement");
      const guarded = () => page.evaluate(() => !dispatchEvent(new Event("beforeunload", { cancelable: true })));
      const update = async () => { const id = "live" + state.seq; state.rows[id] = id; state.facts[id] = { store: "Market" }; state.seq++; await page.locator("#check-" + id).waitFor(); return id; };
      await page.evaluate(() => { window.locks = []; navigator.wakeLock.request = async () => { const lock = { released: false, release: async () => { lock.released = true; } }; window.locks.push(lock); return lock; }; });
      const held = () => page.evaluate(() => window.locks.filter(lock => !lock.released).length);

      // Leaving the page while a tick is on its way.
      let release = state.hold(intents);
      await page.locator("#check-milk").click();
      const question = page.waitForEvent("dialog");
      await page.close({ runBeforeUnload: true });
      const dialog = await question;
      assert.equal(dialog.type(), "beforeunload"); await dialog.dismiss();
      release();
      await page.locator('#check-milk[aria-checked="true"]').waitFor({ state: "attached" });
      assert.equal(await guarded(), false);
      checks.push("closing the page asks while a tick is on its way, and not after");

      // An unconfirmed addition stays while something else is added.
      state.fail.set(intents, "network");
      await field.fill("tea"); await field.press("Enter");
      await page.locator("#capture-retry-0").waitFor({ state: "attached" });
      assert.equal(await guarded(), true);
      state.fail.clear();
      await field.fill("eggs and jam"); await field.press("Enter");
      await said.filter({ hasText: /^Added: eggs, jam$/i }).waitFor({ state: "attached" });
      await ui.button("Retry this addition: tea").focus(); await page.keyboard.press("Enter");
      await said.filter({ hasText: /^Added: tea$/i }).waitFor({ state: "attached" });
      const teas = state.sent.flatMap(({ body }) => body?.intents ?? []).filter(({ payload }) => /tea/i.test(payload.name));
      assert.equal(teas.length, 2); assert.equal(teas[0].id, teas[1].id);
      assert.equal(await page.locator(".capture-request-retry").count(), 0);
      assert.equal(await ui.focused(), "list-switcher");
      assert.equal(await guarded(), false);
      checks.push("an unconfirmed addition outlives the next one, and additions are announced");

      // The store filter hides what was just added.
      await page.locator("#store-filter").selectOption("Market");
      await field.fill("pears"); await field.press("Enter");
      await waitText(page.locator("#notice"), /hidden while the list shows only Market: pears/i);
      await page.locator("#notice").getByRole("button", { name: "Clear filter" }).click();
      const pears = Object.keys(state.rows).find(id => /pears/i.test(state.rows[id]));
      assert.equal(await ui.focused(), "check-" + pears);
      checks.push("an item hidden by the store filter is mentioned and can be shown");

      // Focus on every kind of control while someone else changes the list.
      await page.locator("#store-filter").selectOption("Market");
      const keepsFocus = async ids => { for (const id of ids) { await page.locator("#" + id).focus(); await update(); assert.equal(await ui.focused(), id); } };
      await keepsFocus(["list-sync", "store-filter", "aisle-order"]);
      await page.locator("#aisle-order").click();
      const rows = () => ui.dialog.locator(".favorite-row .item-name").allTextContents(), before = await rows();
      await ui.dialog.locator(".favorite-row").first().getByRole("button").last().focus();
      await page.keyboard.press("Enter"); await page.keyboard.press("Enter");
      assert.deepEqual((await rows()).slice(0, 3), [before[1], before[2], before[0]]);
      await waitText(ui.dialog.getByRole("status"), `${before[0]}: position 3 of ${before.length}`);
      await page.keyboard.press("Shift+Tab"); await page.keyboard.press("Enter"); await page.keyboard.press("Enter");
      assert.match(await ui.focused(), /^aisleDown/);
      assert.deepEqual(await rows(), before);
      await page.keyboard.press("Escape");
      checks.push("an aisle moves with repeated presses and says where it is");

      // Shopping mode comes back after the phone discards the page.
      await page.locator("#list-menu-button").click(); await ui.button("Start shopping").click();
      await page.locator("#list-menu-button").click(); await ui.button("Keep screen awake while shopping").click();
      assert.equal(await held(), 1);
      await page.evaluate(() => { window.locks[0].released = true; document.dispatchEvent(new Event("visibilitychange")); });
      assert.equal(await held(), 1);
      await keepsFocus(["stop-shopping", "late-additions"]);
      const late = await page.locator("#late-additions").textContent();
      assert.match(late, /· 2\./);
      await page.reload();
      await page.locator("#late-additions").waitFor();
      assert.equal(await page.locator("#late-additions").textContent(), late);
      assert.equal(await page.locator("#store-filter").inputValue(), "Market");
      assert.equal(await page.locator("#stop-shopping").isVisible(), true);
      checks.push("shopping mode, the store filter and new items survive a reload");
      for (const id of Object.keys(state.rows)) if (state.facts[id]?.store === "Market") await page.locator("#check-" + id).click();
      await waitText(page.locator("#shop-done"), "Nothing left to pick up at Market. Items left elsewhere: 4.");
      await page.locator("#clear-filter").focus(); await page.keyboard.press("Enter");
      assert.equal(await ui.focused(), "list-switcher");
      for (const id of Object.keys(state.rows)) if (!state.facts[id]?.checked) await page.locator("#check-" + id).click();
      await waitText(page.locator("#shop-done"), "Nothing left to pick up. Leave shopping mode");
      await keepsFocus(["picked-summary", "list-finish"]);
      assert.equal(await page.locator("#shop-done").count(), 0);
      await page.locator("#stop-shopping").focus(); await page.keyboard.press("Enter");
      await page.locator("#capture-name").waitFor();
      assert.equal(await ui.focused(), "list-switcher");
      assert.equal(await page.evaluate(() => sessionStorage.length), 0);
      checks.push("a finished store and a finished list say so, and controls keep the focus through live updates");

      // Favourites.
      await page.locator("#list-menu-button").click(); await ui.button("Favourites").click();
      await page.locator("#favorite-remove-0").focus(); await page.keyboard.press("Enter");
      await ui.button("Remove Rice from favourites").waitFor({ state: "detached" });
      assert.equal(await ui.focused(), "favorite-remove-0");
      state.rows.other = "Other"; state.seq++;
      await page.locator("#check-other").waitFor({ state: "attached" });
      assert.equal(await ui.focused(), "favorite-remove-0");
      await page.keyboard.press("Escape");

      await page.locator("#store-filter").selectOption("Market");
      assert.equal(await page.evaluate(() => sessionStorage.length), 1);
      await page.locator('[data-view="account"]').click();
      await page.locator("#account-security summary").click(); await ui.button("Sign out").click();
      await page.locator(".welcome").waitFor();
      assert.equal(await page.evaluate(() => sessionStorage.length), 0);
      await done(ui, "favourites keep the focus, and signing out forgets the shopping session");

      // Someone stops sharing the list while an addition to it is unconfirmed and its menu is open.
      const removed = await open("/");
      await removed.page.locator("#check-milk").waitFor();
      const asks = () => removed.page.evaluate(() => !dispatchEvent(new Event("beforeunload", { cancelable: true })));
      removed.state.fail.set(intents, "network");
      await removed.page.locator("#capture-name").fill("tea"); await removed.page.locator("#capture-name").press("Enter");
      await removed.page.locator("#capture-retry-0").waitFor({ state: "attached" });
      assert.equal(await asks(), true);
      await removed.page.locator("#list-menu-button").click();
      removed.state.gone = true; removed.state.seq++;
      await removed.page.locator("#new-list").waitFor({ state: "attached" });
      assert.equal(await asks(), false);
      removed.state.fail.set(intents, "not_found");
      await removed.button("Rename list").click();
      await removed.page.locator("#list-name").fill("Mine"); await removed.button("Save changes").click();
      await removed.dialog.getByRole("alert").filter({ hasText: /./ }).waitFor();
      await done(removed, "a list that is gone neither holds the page back nor breaks its open menu");
    }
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

      // The next action succeeds, which must not take away the reason why the one before it failed.
      const releaseDelete = state.hold("/api/lists/list");
      state.fail.set("/api/lists/list", "network");
      await page.locator("#list-menu-button").click(); await ui.button("Delete list").click(); await ui.dialog.getByRole("button", { name: "Confirm" }).click();
      await field.fill("salt"); await field.press("Enter");
      releaseDelete();
      await page.locator("#announcement").filter({ hasText: /^Added: salt$/i }).waitFor({ state: "attached" });
      assert.equal(await page.locator("#notice").filter({ hasText: "The server is unavailable" }).isVisible(), true);
      state.fail.clear();
      const releaseRemoval = state.hold("/api/lists/list/intents");
      await page.locator("#item-edit-bread").click(); await ui.dialog.locator(".edit-actions summary").click();
      await ui.dialog.locator(".edit-actions .danger").click(); await ui.dialog.getByRole("button", { name: "Confirm" }).click();
      await field.fill("figs"); await field.press("Enter");
      releaseRemoval();
      await page.locator("#announcement").filter({ hasText: /^Added: figs$/i }).waitFor({ state: "attached" });
      assert.equal(await page.locator("#notice").filter({ hasText: "Someone changed this item" }).isVisible(), true);
      checks.push("a failure stays readable when a waiting action succeeds after it");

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
