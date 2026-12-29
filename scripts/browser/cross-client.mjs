// Real disposable-server + browser + opt-in Android journey. Never accepts a remote server.
import { createServer, connect } from "node:net";
import { once } from "node:events";
import { spawn } from "node:child_process";
import { readFile, writeFile, mkdir, lstat } from "node:fs/promises";
import { fileURLToPath, pathToFileURL } from "node:url";
import path from "node:path";
import assert from "node:assert/strict";

const root = fileURLToPath(new URL("../../", import.meta.url));
const serial = process.env.ADB_SERIAL, packageName = "io.theficos.usuals.debug";
let stage = "validate-disposable-fixture", browser, instrument, reversed = false, step = 0;
let output, origin, port;
// Removing adb reverse only stops new connections. Also close pooled phone
// connections through a dedicated loopback listener, leaving the browser online.
let online = true;
const phone = createServer(socket => {
  if (!online) { socket.destroy(); return; }
  const relay = connect(Number(port), "127.0.0.1");
  socket.on("error", () => relay.destroy()).on("close", () => relay.destroy());
  relay.on("error", () => socket.destroy()).on("close", () => socket.destroy());
  socket.pipe(relay).pipe(socket);
  sockets.add(socket);
  socket.on("close", () => sockets.delete(socket));
});
const sockets = new Set();
function disconnectPhone() {
  online = false;
  for (const socket of sockets) socket.destroy();
}
const reports = [];
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
const wait = async (action, timeout = 60000) => {
  const end = Date.now() + timeout;
  while (Date.now() < end) { const result = await action(); if (result) return result; await pause(250); }
  throw new Error("stage_timeout");
};
function adb(args, input = null) {
  return new Promise((resolve, reject) => {
    const process = spawn("adb", ["-s", serial, ...args], { stdio: ["pipe", "pipe", "pipe"] });
    let stdout = "";
    process.stdout.on("data", chunk => { stdout += chunk; });
    process.stderr.resume();
    process.on("error", reject);
    process.on("exit", code => code === 0 ? resolve(stdout) : reject(new Error("adb_failed")));
    process.stdin.end(input);
  });
}
async function privateJson(filename) {
  const metadata = await lstat(filename);
  assert.ok(metadata.isFile() && !metadata.isSymbolicLink() && !(metadata.mode & 0o077), "private_fixture_file_required");
  return JSON.parse(await readFile(filename, "utf8"));
}
async function command(action, fields = {}, timeout = 60000) {
  const number = ++step;
  // tee writes a temporary private file; its echoed stdout is captured and never logged.
  await adb(["shell", "run-as", packageName, "tee", "files/cross-client-command.json.tmp"], JSON.stringify({ step: number, action, ...fields }));
  await adb(["shell", "run-as", packageName, "mv", "files/cross-client-command.json.tmp", "files/cross-client-command.json"]);
  const state = await wait(async () => {
    try {
      const value = JSON.parse(await adb(["exec-out", "run-as", packageName, "cat", "files/cross-client-state.json"]));
      return value.step === number ? value : null;
    } catch { return null; }
  }, timeout);
  assert.equal(state.status, "done", "native_stage_failed");
  return state;
}
const byId = (a, b) => a.id.localeCompare(b.id);
const quantities = facts => ({
  quantity: facts.quantity == null ? null : Number(facts.quantity),
  unit: facts.quantity == null ? null : facts.unit
});
const active = projection => Object.values(projection.rows).filter(row => !row.archived && !projection.tombstones[row.id]);
// Revision and lifecycle markers change during Undo. Shopper-visible facts and
// the original records must survive even if all replicas agree on a bad result.
function shoppingFacts({ rows, purchases, trips }) {
  return [[...rows].sort(byId), [...purchases].sort(byId), [...trips].sort(byId)];
}
function proof(label, state, projection) {
  const phoneRows = [...state.rows].sort(byId);
  const serverRows = active(projection).map(({ id, facts }) => ({
    id, name: facts.name, checked: facts.checked === true, note: facts.note ?? null,
    store: facts.store ?? null, ...quantities(facts)
  })).sort(byId);
  assert.deepEqual(phoneRows, serverRows, "row_identity_or_visible_state_disagrees");
  const purchases = Object.values(projection.purchases).map(p => ({
    id: p.id, name: p.name, tripId: p.tripId, boughtAt: p.boughtAt, ...quantities(p)
  }));
  assert.deepEqual([...state.purchases].sort(byId), purchases.sort(byId), "purchases_disagree");
  const trips = Object.entries(projection.trips).map(([id, trip]) => ({ id, closedAt: trip.closedAt }));
  assert.deepEqual([...state.trips].sort(byId), trips.sort(byId), "trips_disagree");
  reports.push({ stage: label, rows: phoneRows, purchases: state.purchases.map(({ id, tripId, name }) => ({ id, tripId, name })) });
}
async function save() { await writeFile(path.join(output, "report.json"), JSON.stringify({ synthetic: true, reports }, null, 2), { mode: 0o600 }); }
try {
  assert.equal(process.env.USUALS_DISPOSABLE_EMULATOR, "1", "explicit_disposable_emulator_required");
  assert.match(serial ?? "", /^emulator-[0-9]+$/, "emulator_serial_required");
  const fixture = path.resolve(process.env.USUALS_PREVIEW_DIRECTORY ?? "");
  assert.ok(fixture.startsWith(path.join(root, "server/build/browser-preview.")), "preview_local_directory_required");
  const directory = await lstat(fixture);
  assert.ok(directory.isDirectory() && !directory.isSymbolicLink() && !(directory.mode & 0o077));
  const ready = await privateJson(path.join(fixture, "ready.json"));
  const credentials = await privateJson(path.join(fixture, "credentials.json"));
  assert.equal(ready.synthetic, true); assert.equal(ready.status, "ready"); assert.equal(ready.origin, credentials.origin);
  origin = credentials.origin;
  const url = new URL(origin);
  assert.equal(url.protocol, "http:"); assert.ok(["localhost", "127.0.0.1"].includes(url.hostname));
  assert.equal(url.origin, origin); assert.ok(url.port); port = url.port;
  const aliceCredential = credentials.accounts.find(account => account.username === "preview_alice");
  const bobCredential = credentials.accounts.find(account => account.username === "preview_bob");
  assert.ok(aliceCredential?.password && bobCredential?.password);
  assert.equal((await adb(["shell", "getprop", "ro.kernel.qemu"])).trim(), "1", "real_device_refused");
  output = path.join(root, "server/build", `cross-client.${Date.now()}`); await mkdir(output, { mode: 0o700 });
  phone.listen(0, "127.0.0.1");
  await once(phone, "listening");
  await adb(["reverse", `tcp:${port}`, `tcp:${phone.address().port}`]); reversed = true;
  await adb(["shell", "run-as", packageName, "mkdir", "-p", "files"]);
  await adb(["shell", "run-as", packageName, "rm", "-f", "files/cross-client-command.json", "files/cross-client-state.json"]);
  instrument = spawn("adb", ["-s", serial, "shell", "am", "instrument", "-w", "-r", "-e", "class", "io.theficos.usuals.CrossClientSyncDeviceTest", "-e", "crossClient", "synthetic", "io.theficos.usuals.debug.test/androidx.test.runner.AndroidJUnitRunner"], { stdio: ["ignore", "pipe", "pipe"] });
  let instrumentationOutput = "", instrumentationExit = null;
  instrument.stdout.on("data", chunk => { instrumentationOutput += chunk; }); instrument.stderr.resume();
  instrument.on("exit", code => { instrumentationExit = code; });
  stage = "native-ready";
  await wait(async () => { try { const state = JSON.parse(await adb(["exec-out", "run-as", packageName, "cat", "files/cross-client-state.json"])); return state.step === 0 && state.status === "ready"; } catch { return false; } });
  const playwright = await import(process.env.PLAYWRIGHT_MODULE ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : "playwright");
  browser = await playwright.chromium.launch({ headless: true, executablePath: process.env.BROWSER_EXECUTABLE });
  const dictionary = JSON.parse(await readFile(path.join(root, "web/locales/en.json"), "utf8"));
  async function login(credential) {
    const context = await browser.newContext();
    await context.addInitScript(() => localStorage.setItem("usuals-tutorial-v2", "complete"));
    const page = await context.newPage(); page.setDefaultTimeout(20000);
    await page.goto(origin);
    await page.getByRole("button", { name: dictionary.localSignIn, exact: true }).click();
    await page.locator("#local-username").fill(credential.username);
    await page.locator("#local-password").fill(credential.password);
    await page.getByRole("dialog").getByRole("button", { name: dictionary.localSignIn, exact: true }).click();
    await page.locator("#list-switcher").waitFor();
    return page;
  }
  stage = "browser-login";
  const alice = await login(aliceCredential), bob = await login(bobCredential);
  // The feed is the public read API. This fixture has a single small shared list.
  async function baseline() {
    return alice.evaluate(async () => {
      const response = await fetch("/api/lists/changes?limit=200", { credentials: "same-origin", cache: "no-store" });
      if (!response.ok) throw new Error("fixture_read_failed");
      return response.json();
    });
  }
  stage = "find-shared-list";
  const lists = await baseline();
  assert.equal(lists.hasMore, false);
  const shared = lists.lists.find(list => list.role === "owner" && list.members.length > 1);
  assert.ok(shared, "synthetic_shared_list_required");
  const listId = shared.id;
  const serverList = async () => {
    const list = (await baseline()).lists.find(list => list.id === listId);
    assert.ok(list, "owner_lost_shared_list");
    return list;
  };
  async function consistent(label) {
    stage = label;
    const state = await command("sync", { expect: "SYNCED" });
    assert.equal(state.selectedListId, listId, "different_selected_list");
    assert.equal(state.pending, 0, "native_changes_remain_pending");
    const list = await serverList(); proof(label, state, list.projection);
    const expected = active(list.projection).map(row => ({
      id: row.id, checked: row.facts.checked === true,
      name: row.facts.name.replace(/^\p{Ll}/u, first => first.toUpperCase())
    })).sort(byId);
    await wait(async () => {
      const visible = await alice.locator("button.check").evaluateAll(nodes => nodes.map(node => ({
        id: node.id.slice("check-".length), checked: node.getAttribute("aria-checked") === "true",
        name: node.closest(".item").querySelector(".item-name").textContent
      })).sort((a, b) => a.id.localeCompare(b.id)));
      return JSON.stringify(visible) === JSON.stringify(expected);
    });
    await save(); return state;
  }
  stage = "browser-creates-bob-offer";
  const link = await bob.evaluate(async () => {
    const { hash } = await import("/src/wire.mjs"), { connectLink } = await import("/src/connect.mjs");
    const secret = crypto.getRandomValues(new Uint8Array(32));
    const me = await fetch("/api/me", { credentials: "same-origin" }).then(response => response.json());
    const response = await fetch("/api/connect/offers", { method: "POST", credentials: "same-origin", headers: { "Content-Type": "application/json", "X-CSRF-Token": me.csrfToken }, body: JSON.stringify({ secretHash: await hash(secret) }) });
    if (!response.ok) throw new Error("offer_failed");
    const offer = await response.json(); const link = connectLink(location.origin, offer.id, secret); secret.fill(0); return link;
  });
  stage = "phone-claims-offer";
  await command("connect", { link, listId });
  await consistent("connected-initial-identities");
  stage = "alice-adds-and-edits";
  await alice.locator("#capture-name").fill("Browser cross client ingredient"); await alice.locator("#capture-name").press("Enter");
  const added = await wait(async () => Object.values((await serverList()).projection.rows).find(row => row.facts.name === "Browser cross client ingredient"));
  await alice.locator(`#item-edit-${added.id}`).click(); await alice.locator("#edit-name").fill("Browser renamed ingredient");
  await alice.getByRole("button", { name: dictionary.save, exact: true }).click();
  await alice.waitForFunction(() => !document.querySelector("dialog").open);
  await wait(async () => (await serverList()).projection.rows[added.id]?.facts.name === "Browser renamed ingredient");
  await consistent("browser-edit-visible-on-phone");
  stage = "phone-adds-and-checks";
  await command("add", { name: "Phone online ingredient" }); await command("check", { id: added.id, checked: true });
  const original = shoppingFacts(await consistent("native-add-check-visible-in-browser"));
  await alice.waitForFunction(id => document.getElementById(`check-${id}`)?.getAttribute("aria-checked") === "true", added.id);
  stage = "browser-finish";
  const before = (await serverList()).projection;
  await alice.locator(".finish-actions").getByRole("button", { name: dictionary.finishShopping, exact: true }).click();
  await alice.locator("#finish-undo").waitFor({ state: "visible" });
  const finished = await consistent("browser-finish-native-witness");
  assert.ok(finished.purchases.length > Object.keys(before.purchases).length);
  await alice.locator("#finish-undo").getByRole("button", { name: dictionary.undo, exact: true }).click();
  await wait(async () => Object.keys((await serverList()).projection.purchases).length === Object.keys(before.purchases).length);
  assert.deepEqual(shoppingFacts(await consistent("browser-undo-native-witness")), original, "browser_undo_changed_shopping_facts");
  stage = "native-finish-undo";
  const phoneFinish = await command("finish"); assert.ok(phoneFinish.finishedCount > 0);
  const nativeFinished = await consistent("native-finish-browser-witness");
  assert.ok(nativeFinished.purchases.length > Object.keys(before.purchases).length);
  await command("undo", { ...(phoneFinish.lastTripId ? { tripId: phoneFinish.lastTripId } : {}) });
  assert.deepEqual(shoppingFacts(await consistent("native-undo-browser-witness")), original, "native_undo_changed_shopping_facts");
  stage = "offline-phone-add";
  disconnectPhone();
  const offlineAddition = await command("add", { name: "Phone offline ingredient" });
  const phoneRow = offlineAddition.rows.find(row => row.name === "Phone offline ingredient");
  assert.ok(phoneRow);
  const offline = await command("sync", { expect: "OFFLINE" }); assert.ok(offline.pending > 0);
  assert.equal(Object.values((await serverList()).projection.rows).some(row => row.facts.name === "Phone offline ingredient"), false);
  await alice.locator("#capture-name").fill("Browser while phone offline"); await alice.locator("#capture-name").press("Enter");
  const browserRow = await wait(async () => active((await serverList()).projection).find(row => row.facts.name === "Browser while phone offline"));
  online = true;
  const reconnected = await consistent("offline-reconnect-convergence");
  for (const [id, name] of [[phoneRow.id, phoneRow.name], [browserRow.id, browserRow.facts.name]]) {
    assert.deepEqual(reconnected.rows.filter(row => row.name === name).map(row => row.id), [id], "addition_lost_or_duplicated");
  }
  stage = "alice-revokes-bob-list-access";
  await alice.locator("#list-menu-button").click(); await alice.getByRole("button", { name: dictionary.share, exact: true }).click();
  const bobName = shared.members.find(member => member.id !== shared.owner.id)?.name;
  await alice.getByRole("button", { name: dictionary.shareRemovePerson.replace("{name}", bobName), exact: true }).click();
  await alice.getByRole("dialog").getByRole("button", { name: dictionary.confirm, exact: true }).click();
  await wait(async () => !(await serverList()).members.some(member => member.name === bobName));
  const revoked = await command("expectRevoked", { listId }); assert.equal(revoked.listPresent, false);
  reports.push({ stage: "membership-revoked", listPresent: revoked.listPresent, pending: revoked.pending }); await save();
  await command("stop");
  await wait(() => instrumentationExit !== null, 30000);
  assert.equal(instrumentationExit, 0); assert.doesNotMatch(instrumentationOutput, /FAILURES!!!|INSTRUMENTATION_FAILED/);
  console.log(JSON.stringify({ status: "passed", synthetic: true, stages: reports.length, output }));
} catch (error) {
  // Browser/ADB diagnostics can include values typed into controls. Report only the bounded stage and error type.
  console.error(JSON.stringify({ status: "failed", stage, type: error.name ?? "Error", step, line: error.stack?.match(/cross-client[.]mjs:([0-9]+)/)?.[1] })); process.exitCode = 1;
} finally {
  await browser?.close();
  if (instrument && instrument.exitCode === null) {
    await command("stop", {}, 5000).catch(() => {});
    instrument.kill("SIGTERM");
  }
  disconnectPhone(); phone.close();
  if (reversed) await adb(["reverse", "--remove", `tcp:${port}`]).catch(() => {});
}
