// Run against production browser assets and synthetic in-memory HTTP responses only.
import { createServer } from "node:http";
import { readFile, readdir, mkdir, writeFile } from "node:fs/promises";
import { fileURLToPath, pathToFileURL } from "node:url";
import path from "node:path";
import assert from "node:assert/strict";
import { pageJourney } from "./pages.mjs";

const root = fileURLToPath(new URL("../../", import.meta.url));
const engine = process.env.BROWSER_ENGINE ?? "chromium";
const output = process.env.BROWSER_OUTPUT ?? "/tmp/usuals-browser-journeys";
await mkdir(output, { recursive: true });
const packsDir = path.join(root, "core/parse/src/main/resources/input-language");
const packs = await Promise.all((await readdir(packsDir)).filter(name => name.endsWith(".properties")).map(async name =>
  Object.fromEntries((await readFile(path.join(packsDir, name), "utf8")).split("\n").filter(line => line.includes("=") && !line.startsWith("#")).map(line => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1)]))));
const server = createServer(async (req, res) => {
  try {
    const pathname = new URL(req.url, "http://localhost").pathname;
    if (pathname === "/assets/input-language.json") { res.setHeader("Content-Type", "application/json"); res.end(JSON.stringify(packs)); return; }
    const relative = pathname === "/" ? "index.html" : pathname.slice(1);
    const filename = path.resolve(root, "web", relative);
    if (!filename.startsWith(path.join(root, "web") + path.sep)) throw new Error("path");
    const data = await readFile(filename);
    res.setHeader("Content-Type", filename.endsWith("mjs") ? "text/javascript" : filename.endsWith("css") ? "text/css" : filename.endsWith("json") ? "application/json" : filename.endsWith("svg") ? "image/svg+xml" : filename.endsWith("ttf") ? "font/ttf" : "text/html");
    res.end(data);
  } catch { res.statusCode = 404; res.end(); }
});
await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
const origin = `http://127.0.0.1:${server.address().port}`;
let browser;
const reports = [];
// Keep the failing viewport even when a setup or focus assertion aborts before the first screenshot.
const evidence = { stage: "dependencies", width: null, checks: [] };
try {
  if (process.env.GITHUB_ACTIONS === "true") assert.ok(process.env.AXE_MODULE, "CI browser checks require axe-core");
  const playwright = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : "playwright");
  evidence.stage = "launch";
  browser = await playwright[engine].launch({ headless: true, ...(process.env.BROWSER_EXECUTABLE ? { executablePath: process.env.BROWSER_EXECUTABLE } : {}) });
  evidence.stage = "pages";
  const pageChecks = await pageJourney(browser, origin);
  for (const width of [390, 1280]) {
    const checks = [], accessibilityScans = [];
    Object.assign(evidence, { stage: "journey", width, checks });
    const context = await browser.newContext({ viewport: { width, height: 900 }, reducedMotion: "reduce" });
    await context.addInitScript(() => localStorage.setItem("usuals-tutorial-v2", "complete"));
    const page = await context.newPage(), errors = [];
    let peer = null, peerContext = null;
    page.setDefaultTimeout(15000);
    page.on("pageerror", error => errors.push(error.message));
    const projection = { name: "Synthetic groceries", rows: {}, tombstones: {}, aliases: {}, preferences: {}, conflicts: {}, rejected: {}, purchases: {}, trips: {} };
    for (let i = 0; i < 10; i++) projection.rows[`row${i}`] = { id: `row${i}`, lifecycle: `life${i}`, revisions: {}, facts: { key: `grocery ${i}`, name: `Grocery ${i}`, checked: false, checkedAt: null, quantity: null, unit: null, position: i, createdAt: 1 } };
    for (let trip = 0; trip < 200; trip++) {
      projection.trips[`trip${trip}`] = { closedAt: 1700000000000 + trip * 86400000 };
      for (let item = 0; item < 25; item++) projection.purchases[`purchase${trip}-${item}`] = { tripId: `trip${trip}`, key: `history ${trip} product ${item}`, name: `History ${trip} product ${item}`, boughtAt: 1700000000000 + trip * 86400000, quantity: "1.0", unit: "PIECE" };
    }
    const list = { id: "synthetic-list", seq: 1, role: "owner", owner: { id: "me", name: "Synthetic shopper" }, members: [{ id: "me", name: "Synthetic shopper", role: "owner" }], projection, archived: false };
    let failPreference = true, rejectImport = true, droppedReply = false, editWrites = 0, preferenceWrites = 0;
    let inventoryCalls = 0, catalogCalls = 0, offerPolls = 0;
    const operationIds = new Set(), checked = [], bananas = [], finishes = [];
    let releaseCheck = null;
    const slowCheck = new Promise(resolve => { releaseCheck = resolve; });
    const json = (route, body, status = 200) => route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });
    const routeHandler = async route => {
      const url = new URL(route.request().url()), pathname = url.pathname;
      const isPeer = peer && route.request().frame().page() === peer;
      const visibleList = () => ({ ...list, role: isPeer ? "editor" : "owner" });
      if (url.origin !== origin) throw new Error("external request");
      if (pathname === "/api/locale-inventory") {
        inventoryCalls++;
        if (inventoryCalls === 1) return json(route, { code: "unavailable" }, 503);
        return json(route, [{ code: "en", nativeName: "English" }, { code: "it", nativeName: "Italiano" }, { code: "de", nativeName: "Deutsch" }]);
      }
      if (pathname === "/locales/en.json") { catalogCalls++; if (catalogCalls === 2) return json(route, {}, 503); return route.continue(); }
      if (pathname === "/auth/config") return json(route, { enabled: true, localEnabled: true, oidcEnabled: false, directoryVisibility: "collaborators" });
      if (pathname === "/api/me") return json(route, { user: { id: isPeer ? "peer" : "me", name: isPeer ? "Other synthetic shopper" : "Synthetic shopper", username: isPeer ? "peer" : "synthetic", local: true }, csrfToken: "synthetic-csrf" });
      if (pathname === "/model-origins.json") return json(route, { origins: [] });
      if (pathname === "/v1/instance") return json(route, { ai: false, occasionPacks: true });
      if (pathname === "/v1/capabilities") return json(route, { historyDeletion: true });
      if (pathname === "/api/connect/offers") return json(route, { id: "00000000-0000-4000-8000-000000000001", expiresAt: Date.now() - 1200000 });
      if (pathname.startsWith("/api/connect/offers/")) return ++offerPolls === 1 ? route.abort("failed") : json(route, { code: "not_found" }, 404);
      if (pathname === "/api/connections") return json(route, { connections: [] });
      if (pathname === "/api/sessions") return json(route, { sessions: [] });
      if (pathname === "/api/lists/changes") {
        await new Promise(resolve => setTimeout(resolve, 120));
        const initial = !url.searchParams.has("cursor");
        return json(route, { cursor: String(list.seq), reset: initial, hasMore: false, lists: initial || url.searchParams.get("cursor") !== String(list.seq) ? [visibleList()] : [], removed: [] });
      }
      if (pathname.endsWith("/intents")) {
        const operations = route.request().postDataJSON().intents, results = [];
        const lost = operations.length === 1 && operations[0].kind === "capture" && operations[0].payload.rawText === "2 bananas";
        if (lost) bananas.push(operations[0]);
        await new Promise(resolve => setTimeout(resolve, 80));
        for (const operation of operations) {
          const payload = operation.payload;
          if (operationIds.has(operation.id)) { results.push({ id: operation.id, outcome: "no_op" }); continue; }
          if (operation.kind === "preference") {
            preferenceWrites++;
            if (failPreference) { failPreference = false; return json(route, { code: "unavailable" }, 503); }
            projection.preferences[payload.key] = { ...payload.changes, revision: operation.id };
          } else if (operation.kind === "edit") {
            editWrites++; Object.assign(projection.rows[payload.target].facts, payload.changes);
          } else if (operation.kind === "check") {
            if (payload.target === "late") await slowCheck;
            checked.push(payload.target); Object.assign(projection.rows[payload.target].facts, { checked: payload.checked, checkedAt: payload.checkedAt });
          } else if (operation.kind === "finish") {
            finishes.push(payload.rows.map(row => row.id));
            const itemIds = finishes.at(-1).filter(id => id !== "row1");
            for (const id of itemIds) projection.rows[id].archived = true;
            projection.closes = { [operation.id]: { tripId: payload.tripId, itemIds } };
            projection.conflicts[operation.id] = { code: "stale" };
          } else if (operation.kind === "undo") {
            for (const id of projection.closes[payload.finishId].itemIds) projection.rows[id].archived = false;
            projection.cancelledCloses = [payload.finishId];
          } else if (["reuse", "pack", "capture"].includes(operation.kind)) {
            if (payload.key === "vanilla" && operation.kind === "capture") {
              projection.conflicts[operation.id] = { code: "variant", current: { ...payload, note: "Pods" },
                incoming: { ...payload, note: "Extract" } };
              results.push({ id: operation.id, outcome: "conflict" }); continue;
            }
            if (payload.name === "RejectMe" && rejectImport) { rejectImport = false; results.push({ id: operation.id, outcome: "rejected" }); continue; }
            if (!Object.values(projection.rows).some(row => row.facts.key === payload.key)) projection.rows[payload.proposedId] = { id: payload.proposedId, lifecycle: operation.id, revisions: {}, facts: { ...payload, checked: false, checkedAt: null } };
          }
          operationIds.add(operation.id); results.push({ id: operation.id, outcome: "applied" });
        }
        list.seq++;
        if (lost && bananas.length === 1) return route.abort("failed");
        if (operations.length === 50 && !droppedReply) { droppedReply = true; return route.abort("failed"); }
        return json(route, { list: visibleList(), results });
      }
      return route.continue();
    };
    await page.route("**/*", routeHandler);
    async function scan(label, target = page) {
      if (!process.env.AXE_MODULE) return;
      evidence.stage = "axe-" + label;
      if (!await target.evaluate(() => !!window.axe)) await target.addScriptTag({ path: process.env.AXE_MODULE });
      const violations = await target.evaluate(async () => { const result = await axe.run(document, { runOnly: { type: "tag", values: ["wcag2a", "wcag2aa", "wcag21aa"] } }); return result.violations.map(({ id, impact, nodes }) => ({ id, impact, nodes: nodes.map(node => ({ target: node.target, summary: node.failureSummary })) })); });
      accessibilityScans.push({ label, violations });
      await target.screenshot({ path: path.join(output, `${engine}-${width}-${label}.png`) });
      evidence.stage = "journey";
    }
    await page.goto(origin);
    for (let failure = 0; failure < 2; failure++) {
      await page.getByText("Unable to start. Check your connection and try again.", { exact: true }).waitFor();
      await page.getByRole("button", { name: "Retry", exact: true }).click();
    }
    checks.push("inventory and selected catalog startup failures recover through Retry");
    await page.locator("#check-row0").waitFor();
    await page.evaluate(() => { for (let i = 0; i < 10; i++) document.getElementById(`check-row${i}`).click(); });
    await page.waitForFunction(() => document.querySelectorAll('button.check[aria-checked="true"]').length === 10);
    assert.equal(new Set(checked).size, 10); assert.equal(checked.length, 10); console.log("progress", width, checks.length); checks.push("ten delayed checks persist exactly once");
    peerContext = await browser.newContext({ viewport: { width, height: 900 } });
    await peerContext.addInitScript(() => localStorage.setItem("usuals-tutorial-v2", "complete"));
    peer = await peerContext.newPage(); peer.setDefaultTimeout(15000);
    peer.on("pageerror", error => errors.push(`peer: ${error.message}`));
    await peer.route("**/*", routeHandler);
    await peer.goto(origin); await peer.locator("#capture-name").waitFor();
    await page.getByText("Picked up (10)", { exact: true }).click();
    await page.locator("#item-edit-row0").click();
    await page.locator("#edit-name").fill("Renamed grocery");
    await peer.locator("#capture-name").fill("Concurrent ingredient");
    await peer.locator("#capture-name").press("Enter");
    await page.waitForFunction(() => document.querySelectorAll("button.check").length === 11);
    assert.equal(await page.locator("#edit-name").inputValue(), "Renamed grocery");
    checks.push("another account writes concurrently without replacing the open edit draft");
    await page.getByText("Set repeat rule", { exact: true }).click();
    await page.locator("#edit-repeat").fill("7");
    await page.getByRole("button", { name: "Save changes", exact: true }).click();
    await page.getByRole("alert").filter({ hasText: "Item details were saved" }).waitFor();
    assert.equal(await page.locator("#edit-name").inputValue(), "Renamed grocery");
    await scan("partial-item-save");
    await page.getByRole("button", { name: "Save changes", exact: true }).click();
    await page.waitForFunction(() => !document.querySelector("dialog").open);
    assert.equal(editWrites, 1); assert.equal(preferenceWrites, 2); console.log("progress", width, checks.length); checks.push("partial item Save retries preference only");
    await page.locator("#list-menu-button").focus();
    await peer.locator("#capture-name").fill("Remote ingredient");
    await peer.locator("#capture-name").press("Enter");
    await page.waitForFunction(() => document.querySelectorAll("button.check").length === 12);
    assert.equal(await page.evaluate(() => document.activeElement.id), "list-menu-button"); console.log("progress", width, checks.length); checks.push("live refresh preserves keyboard focus");
    const keyboardRow = page.locator('button.check[aria-checked="false"]').first();
    const keyboardId = await keyboardRow.getAttribute("id");
    await keyboardRow.focus(); await page.keyboard.press("Space");
    await page.waitForFunction(id => document.getElementById(id)?.getAttribute("aria-checked") === "true", keyboardId);
    assert.equal(checked.filter(id => `check-${id}` === keyboardId).length, 1);
    checks.push("keyboard Space records one check while native focus remains usable");
    const field = page.locator("#capture-name");
    await field.fill("2 bananas"); await field.press("Enter");
    await page.locator(".capture-retry").waitFor();
    await field.fill("Another draft");
    await page.getByRole("button", { name: "Retry this addition" }).click();
    await page.locator(".capture-retry").waitFor({ state: "detached" });
    assert.equal(await field.inputValue(), "Another draft");
    assert.equal(bananas.length, 2);
    assert.deepEqual(bananas[0], bananas[1]);
    assert.equal(bananas[0].payload.quantity, "2.0");
    checks.push("ambiguous capture retries the same ID without losing newer text");
    await page.locator("#history-shortcut").click();
    await page.locator("#history-search").waitFor();
    const start = performance.now();
    const historyMetrics = await page.locator(".history-trips").evaluate(node => ({ nodes: node.querySelectorAll("*").length, buttons: node.querySelectorAll("button").length, summaries: node.querySelectorAll("summary").length }));
    assert.equal(historyMetrics.summaries, 30); assert.ok(historyMetrics.buttons < 60);
    await page.locator("#history-search").fill("history 0 product");
    await page.waitForFunction(() => document.querySelectorAll(".history-trip").length === 1);
    const searchMs = performance.now() - start;
    await page.locator("#history-search").fill("");
    for (const index of [169, 139]) {
      await page.locator("#history-more").press("Enter");
      assert.equal(await page.evaluate(() => document.activeElement.id), "trip-trip" + index);
    }
    await page.locator("#history-search").fill("no matching grocery");
    await page.getByRole("button", { name: "Clear search", exact: true }).click();
    assert.equal(await page.evaluate(() => document.activeElement.id), "history-search");
    checks.push("pagination focuses first new summary and clearing no-match restores search");
    await page.locator("#trip-trip198").click();
    list.seq++;
    await page.waitForTimeout(300);
    assert.equal(await page.locator("#trip-trip198").evaluate(node => node.parentElement.open), true);
    console.log("progress", width, checks.length); checks.push("200-shop history mounts open contents, pages summaries, searches all and retains expansion");
    await page.keyboard.press("Escape");
    await page.locator("#list-menu-button").click();
    await page.getByRole("button", { name: "Import list or recipe", exact: true }).click();
    await page.locator("#import-markdown").fill("Accepted ingredient\nRejectMe");
    await page.getByRole("button", { name: "Review items", exact: true }).click();
    await page.getByRole("button", { name: "Add to list (2)", exact: true }).click();
    await page.locator(".import-dialog .dialog-error").filter({ hasText: "Could not" }).waitFor();
    assert.equal(await page.locator("dialog").evaluate(node => node.open), true);
    await scan("rejected-import-review");
    await page.getByRole("button", { name: "Add to list (1)", exact: true }).click();
    await page.waitForFunction(() => !document.querySelector("dialog").open);
    console.log("progress", width, checks.length); checks.push("mixed import keeps rejected row available for retry");
    await page.locator("#list-menu-button").click();
    await page.getByRole("button", { name: "Import list or recipe", exact: true }).click();
    await page.locator("summary").filter({ hasText: "Open text or Markdown file" }).click();
    await page.locator("#import-markdown-file").setInputFiles({ name: "synthetic-list.md", mimeType: "text/markdown", buffer: Buffer.from(Array.from({ length: 150 }, (_, i) => `Upload ingredient ${i}`).join("\n")) });
    await page.getByRole("button", { name: "Add to list (150)", exact: true }).click();
    await page.locator(".import-dialog .dialog-error").filter({ hasText: "Could not" }).waitFor();
    assert.equal(droppedReply, true);
    await page.getByRole("button", { name: "Add to list (50)", exact: true }).click();
    await page.waitForFunction(() => !document.querySelector("dialog").open);
    assert.equal(Object.values(projection.rows).filter(row => row.facts.name.startsWith("Upload ingredient")).length, 150);
    console.log("progress", width, checks.length); checks.push("real file upload recovers lost second batch without duplicate rows");
    await page.locator("#list-menu-button").click();
    await page.getByRole("button", { name: "Start shopping", exact: true }).click();
    await page.locator(".shopping-banner").waitFor();
    await page.locator(".picked-section summary").evaluate(node => node.scrollIntoView({ block: "start" }));
    const finishBox = await page.locator(".picked-section .finish-actions .secondary").boundingBox();
    assert.ok(finishBox.y >= 0 && finishBox.y + finishBox.height <= 900, "Finish stays on screen");
    projection.rows.late = { id: "late", lifecycle: "life", revisions: {}, facts: {
      key: "pear", name: "Pear", quantity: "3.0", unit: "PIECE", note: "Ripe", store: "Market", checked: false, position: 0 } };
    list.seq++;
    await page.locator("#store-filter").selectOption("Market");
    await page.locator(".late-additions").click();
    assert.equal(await page.evaluate(() => document.activeElement.id), "check-late");
    await page.locator("#check-late .quantity-badge").click();
    assert.ok(await page.locator(".picked-section .finish-actions .secondary").isDisabled());
    await page.locator("#list-menu-button").click();
    const checkout = page.locator("dialog .finish-actions .secondary");
    assert.ok(await checkout.isDisabled());
    assert.match(await page.locator("#menu-finish-scope").innerText(), /11 picked items, including 11 hidden/);
    releaseCheck();
    await page.waitForFunction(() => !document.querySelector("dialog .finish-actions .secondary").disabled);
    assert.match(await page.locator("#menu-finish-scope").innerText(), /12 picked items, including 11 hidden/);
    await checkout.click();
    await page.locator("#finish-undo").waitFor();
    assert.match(await page.locator("#finish-undo").innerText(), /Grocery 1/);
    assert.equal(finishes.length, 1);
    assert.ok(finishes[0].includes("late"));
    assert.equal(checked.filter(id => id === "late").length, 1);
    await page.locator("#finish-undo").getByRole("button", { name: "Undo", exact: true }).click();
    await page.locator("#finish-undo").waitFor({ state: "detached" });
    assert.equal(projection.rows.late.archived, false);
    await page.getByRole("button", { name: "Leave shopping mode", exact: true }).click();
    checks.push("late addition, quantity tap, both guarded Finish controls, updated hidden scope, partial and Undo");
    await field.fill("2 Vanilla"); await field.press("Enter");
    await page.getByRole("button", { name: "Review differences (1)" }).click();
    const modal = page.locator("dialog");
    assert.match(await modal.innerText(), /Pods/);
    assert.match(await modal.innerText(), /Extract/);
    await scan("variant-review");
    await modal.getByLabel("Choose a different name").fill("Vanilla extract");
    await modal.getByRole("button", { name: "Add separately" }).click();
    await modal.waitFor({ state: "hidden" });
    const variants = Object.values(projection.rows).filter(row => row.facts.name === "Vanilla extract");
    assert.equal(variants.length, 1);
    assert.equal(variants[0].facts.note, "Extract");
    checks.push("a conflicting variant retains its details under a separate name");
    await page.locator('[data-view="account"]').click();
    await page.getByText("SIGNED IN AS", { exact: true }).waitFor();
    await page.getByRole("button", { name: "Connect a phone", exact: true }).click();
    await page.getByText("Connection interrupted. Retrying until the code expires.", { exact: true }).waitFor();
    await page.getByText("This code expired. Create a new one.", { exact: true }).waitFor();
    assert.equal(await page.locator(".pair-qr").count(), 0);
    assert.equal(await page.getByRole("button", { name: "Create a new code", exact: true }).isVisible(), true);
    await scan("expired-phone-offer");
    await page.keyboard.press("Escape");
    checks.push("phone offer survives an outage and a wrong device clock, and ends when the server says so");
    await page.reload();
    await page.getByText("SIGNED IN AS", { exact: true }).waitFor();
    await page.goBack();
    await page.locator("#list-switcher").waitFor();
    console.log("progress", width, checks.length); checks.push("browser reload and Back restore working context");
    await scan("list");
    await page.locator("#preferences").click();
    await page.getByRole("button", { name: "What’s new, unread updates" }).click();
    const entries = page.locator(".whats-new-entry h3");
    await entries.first().waitFor();
    assert.deepEqual((await entries.allTextContents()).slice(0, 4), [
      "Write amounts your way", "Keep the screen on while you shop",
      "Find your way around the store", "Buy the right amount",
    ]);
    await scan("whats-new");
    await page.locator(".whats-new-page > button").first().click();
    await page.getByRole("button", { name: "What’s new", exact: true }).waitFor();
    assert.equal(await page.locator(".whats-new-dot").count(), 0);
    await page.keyboard.press("Escape");
    checks.push("opening the shopping update clears its dot and retains the earlier palette entry");
    await page.emulateMedia({ colorScheme: "dark" });
    await page.evaluate(() => localStorage.setItem("usuals-language", "de"));
    await page.reload();
    await page.locator("#list-switcher").waitFor();
    assert.equal(await page.locator("html").getAttribute("lang"), "de");
    await scan("german-dark-list");
    checks.push("German dark appearance remains accessible at narrow and desktop widths");
    await page.screenshot({ path: path.join(output, `${engine}-${width}.png`), fullPage: false });
    if (width === 1280) {
      // A 640 CSS-pixel viewport at DPR 2 models 200% desktop zoom without bypassing responsive media queries.
      const reflowContext = await browser.newContext({ viewport: { width: 640, height: 450 }, deviceScaleFactor: 2, colorScheme: "dark", storageState: await context.storageState() });
      const reflowPage = await reflowContext.newPage(); reflowPage.setDefaultTimeout(15000);
      reflowPage.on("pageerror", error => errors.push(`reflow: ${error.message}`));
      await reflowPage.route("**/*", routeHandler); await reflowPage.goto(page.url());
      await reflowPage.locator("#list-switcher").waitFor();
      await scan("german-dark-zoom200", reflowPage);
      assert.equal(await reflowPage.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), true);
      await reflowPage.screenshot({ path: path.join(output, `${engine}-${width}-zoom200.png`) });
      await reflowContext.close();
    }
    const accessibility = process.env.AXE_MODULE ? accessibilityScans.flatMap(scan => scan.violations.map(violation => ({ screen: scan.label, ...violation }))) : null;
    assert.deepEqual(errors, []);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), true, "no horizontal overflow");
    reports.push({ engine, width, checks, history: { ...historyMetrics, searchMs }, accessibility, accessibilityScans: accessibilityScans.map(scan => scan.label), errors });
    await writeFile(path.join(output, `${engine}.json`), JSON.stringify(reports, null, 2));
    if (accessibility) {
      assert.equal(accessibilityScans.length, width === 1280 ? 8 : 7, "incomplete accessibility scan");
      assert.equal(accessibility.length, 0, "WCAG A/AA automated violations; inspect JSON report");
    }
    await peerContext?.close();
    await context.close();
  }
  console.log(JSON.stringify({ engine, scenarios: reports.length, checks: reports.reduce((sum, report) => sum + report.checks.length, pageChecks.length), accessibilityViolations: reports.map(report => report.accessibility?.length ?? null), output }));
} catch (error) {
  await writeFile(path.join(output, "failure.json"), JSON.stringify(evidence, null, 2));
  throw error;
} finally { await browser?.close(); await new Promise(resolve => server.close(resolve)); }
