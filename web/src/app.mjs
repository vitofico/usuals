import { aisleOrder, downloadPurchases, ShoppingBaseline } from "./shopping-tools.mjs";
import { CaptureRequests, CheckQueue, checkoutScope, completion } from "./shopping-actions.mjs";
import { collectVariants, saveVariant } from "./capture-variants.mjs";
import { units } from "./units.mjs";
import { importSender } from "./import-session.mjs";
import { accountDialogs } from "./account-dialogs.mjs";
import { occasionPacksDialog } from "./occasion-packs-dialog.mjs";
import { requireThat, hash } from "./wire.mjs";
import { RunScope, request } from "./client.mjs";
import { ListStore, ListFeed, ListsApi, access, archivedAction, arrange, problem } from "./lists.mjs";
import { rows as listRows, isChecked, intent, canonical, check, edit, rename, finish, undo, decimal } from "./intents.mjs";
import { normalize } from "./identity.mjs";
import { listColors, listColor, colorChange } from "./list-colors.mjs";
import { DAY, itemKey, preferenceKey, preferenceKeys, historyTrips, reviewCandidates, addAgain, unchangedRow, guardedRemoval, suggestionNames, ShoppingChoices, localShoppingRecords } from "./shopping.mjs";
import { deleteShopDialog } from "./history-delete.mjs";
import { shoppingStatsSection } from "./shopping-stats.mjs";
import { palettes, readPalette, writePalette, backgroundStyles, readBackgroundStyle, writeBackgroundStyle, readCompactMode, writeCompactMode } from "./appearance.mjs";
import { BrowserActivity, NotificationChoices } from "./notifications.mjs";
import { tutorialCompleted, completeTutorial } from "./tutorial.mjs";
import { WhatsNewStatus, compactModeUpdate, latestUpdate } from "./whats-new.mjs";
import { qrMatrix } from "./qr.mjs";
import { connectLink, connectAppLink, parseConnectLink, connectionCode } from "./connect.mjs";
import { importDialog } from "./import-dialog.mjs";
import { forgetLegacyVault } from "./legacy.mjs";
import { DialogFocus, DialogCancellation } from "./dialog-focus.mjs";
import { invitationToken, InvitationsApi } from "./invitations.mjs";
import { icon } from "./icons.mjs";
import { categories, categoryClassifier, groupByCategory } from "./categories.mjs";
import { sharedLine } from "./import.mjs";
import { utteranceParser } from "./utterance.mjs";
import { accountName, accountLogin, signInProblem } from "./account-identity.mjs";

forgetLegacyVault();
let pendingInvitationToken = invitationToken(location), invitation = null;
if (location.pathname === "/join") history.replaceState(null, "", "/join");
let signInFailure = signInProblem(location.href);
if (new URL(location.href).searchParams.has("signin")) {
  const url = new URL(location.href); url.searchParams.delete("signin");
  history.replaceState(null, "", url);
}
const ticketPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
// A phone without a signed-in computer nearby opens /?connect=<ticket>; the ticket waits in this tab through sign-in.
let pendingConnectionId = null, connectionDone = false;
try {
  const candidate = new URL(location.href).searchParams.get("connect");
  if (candidate && ticketPattern.test(candidate)) sessionStorage.setItem("usuals-connect-request", candidate);
  pendingConnectionId = sessionStorage.getItem("usuals-connect-request");
} catch { pendingConnectionId = new URL(location.href).searchParams.get("connect"); }
// A computer's connect QR opened by a phone camera: it only hands the code to the app, so it needs no sign-in here.
let pendingConnect = (() => {
  try { return location.pathname === "/connect" && location.hash.startsWith("#1.") ? (parseConnectLink(location.href), location.href) : null; }
  catch { return null; }
})();
const spaced = (code) => code.slice(0, 3) + " " + code.slice(3);
const $ = (id) => document.getElementById(id);
function localStore() {
  try { return localStorage; } catch { return null; }
}
let palette = readPalette(localStore());
let backgroundStyle = readBackgroundStyle(localStore());
let compactMode = readCompactMode(localStore());
const whatsNewStatus = new WhatsNewStatus(localStore());
let whatsNewReturnView = "list";
document.documentElement.dataset.compactList = String(compactMode);
let tutorialSeen = tutorialCompleted(localStore()), tutorialActive = false;
function applyAppearance() {
  document.documentElement.dataset.palette = palette;
  document.documentElement.dataset.backgroundStyle = backgroundStyle;
  document.querySelector('meta[name="theme-color"]').content =
    getComputedStyle(document.documentElement).getPropertyValue("--primary").trim();
}
applyAppearance();
window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", applyAppearance);
let uiScope = new RunScope();
const api = (path, options = {}) => request(path, { ...options, scope: uiScope });
let importResources = null, instanceRequest = null;
function instanceInfo() {
  return instanceRequest ??= api("/v1/instance").catch(() => { instanceRequest = null; return { ai: false }; });
}
function loadImportResources() {
  if (!importResources) importResources = Promise.all([languagePacks(), api("/model-origins.json"), instanceInfo()])
    .catch(error => { importResources = null; throw error; });
  return importResources;
}
let localeNames = {}, availableLocales = ["en"],
  dictionary = {},
  locale = "en",
  account = null,
  config = null,
  view = "list",
  screen = null,
  selected = null,
  generation = 0,
  busy = false,
  dialogCleanup = null,
  dialogRefresh = null,
  store = null,
  lists = null,
  feed = null,
  syncState = "",
  notificationChoices = null,
  activity = null;
// One read of the input-language packs feeds capture parsing, category grouping and imports. Until it succeeds the
// capture box adds what was typed as one item and the list stays one ungrouped section; a later caller retries it.
let classify = null, parseCapture = null, packsRequest = null;
const languagePacks = () => packsRequest ??= request("/assets/input-language.json").then((packs) => {
  classify = categoryClassifier(packs);
  parseCapture = utteranceParser(packs);
  if (screen === "lists") renderLists();
  return packs;
}).catch((error) => { packsRequest = null; throw error; });
languagePacks().catch(() => {});
const invitations = new InvitationsApi({ transport: api, csrf: () => account?.csrfToken });
const t = (key, values = {}) => {
  let value = dictionary[key] ?? dictionary.invalid ?? key;
  for (const [name, replacement] of Object.entries(values))
    value = value.replaceAll(`{${name}}`, () => String(replacement));
  return value;
};
function el(tag, attributes = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attributes)) {
    if (key.startsWith("on")) node.addEventListener(key.slice(2), value);
    else if (key === "class") node.className = value;
    else if (key === "value") node.value = value;
    else if (key === "checked") node.checked = value;
    else if (value !== undefined && value !== null) node.setAttribute(key, String(value));
  }
  for (const child of children.flat())
    if (child !== null && child !== undefined)
      node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  return node;
}
const button = (label, action, kind = "secondary", attributes = {}) =>
  el("button", { type: "button", class: kind, onclick: action, ...attributes }, label);
const replace = (node, ...children) => node.replaceChildren(...children.flat().filter((child) => child != null));
const paragraph = (key, kind = "lede", values = {}) => el("p", { class: kind }, t(key, values));
const brandCollage = (kind = "", artwork = null) => el("div", {
  class: `brand-collage ${kind}`, "data-artwork": artwork, "aria-hidden": "true",
},
  ...["secondary", "tertiary", "paper", "primary"].map((role) => el("span", { class: `collage-${role}` })));
const loadingAppearance = () => el("div", { class: "loading-appearance", role: "status" },
  brandCollage("loading-collage"), paragraph("loading", "helper"));
/**
 * `action` is an optional [label, handler] pair, such as Undo. An open dialog covers the page and makes it inert,
 * so the notice moves into it, and closeDialog returns it.
 */
function notice(key, error = false, values = {}, action = null) {
  const node = $("notice"), dialog = $("dialog");
  if (dialog.open) dialog.prepend(node);
  node.replaceChildren(t(key, values), ...(action ? [" ", button(action[0], action[1], "text-button")] : []),
    " ", button(t("notificationDismiss"), clearNotice, "text-button"));
  node.classList.toggle("error", error);
  node.hidden = false;
}
function clearNotice() {
  $("notice").hidden = true;
}
function failure(error) {
  if (error?.name === "AbortError" || error?.code === "locked") return;
  if (error?.code === "unauthenticated" && account) {
    signedOut();
    return;
  }
  notice(dictionary[error?.code] ? error.code : "serverUnavailable", true);
}
async function act(action, { rerender = true } = {}) {
  if (busy) return;
  busy = true;
  if ($("notice").parentElement === $("dialog")) clearNotice();
  const own = generation;
  try {
    await action();
    if (own === generation && rerender) await render();
  } catch (error) {
    if (own === generation) failure(error);
  } finally {
    if (own === generation) busy = false;
  }
}
function setSync(state) {
  syncState = state;
  for (const node of document.querySelectorAll("[data-sync-status]")) {
    const label = account && state ? t(state) : t("synced");
    node.querySelector(".sync-glyph").replaceChildren(syncIcon(state));
    node.setAttribute("aria-label", `${t("syncDetails")}: ${label}`);
    node.title = label;
    node.disabled = !account;
    node.dataset.syncState = state;
  }
  for (const node of document.querySelectorAll("[data-sync-details]")) node.textContent = t(state || "synced");
}
const syncIcon = (state) => icon(state === "synced" ? "check" : state === "offline" ? "offline" : "sync");
function startLists() {
  notificationChoices = new NotificationChoices(localStore(), account.user.id);
  activity = new BrowserActivity(notificationChoices);
  store = new ListStore();
  lists = new ListsApi({ store, csrf: () => account.csrfToken, transport: api });
  feed = new ListFeed({
    store,
    onUpdate: () => {
      dialogRefresh?.();
      if (screen === "lists") renderLists();
      if (screen === "whats-new") updateWhatsNewCompactAction();
    },
    onPage: (page, { live }) => {
      const summary = activity.consume(page, { lists: store.lists, live, selected: screen === "lists" ? selected : null, visible: !document.hidden });
      if (summary.items || summary.shops) showActivity(summary);
    },
    onStatus: setSync, onDisplayError: () => notice("displayError", true),
    onSignedOut: () => signedOut(),
  });
  feed.start();
}
/** Ends everything that belongs to the signed-in account: its lists, its requests and any open dialog. */
async function leaveAccount(message = null) {
  generation++;
  feed?.stop();
  uiScope.stop();
  uiScope = new RunScope();
  store = lists = feed = selected = notificationChoices = activity = null;
  clearActivity();
  lastFinish = null; checks = new CheckQueue(); captureRequests.clear(); variants.clear();
  captureInput.value = ""; captureScope = null; pickedOpen.clear();
  shoppingModes.clear(); storeFilters.clear(); reviewProgress = null;
  account = null;
  if (invitation && invitation.state !== "none") invitation = { state: "signin" };
  busy = false;
  view = "list";
  closeDialog();
  setSync("");
  await render();
  if (message) notice(message, true);
}
const signedOut = () => leaveAccount("unauthenticated").catch(() => {});
function title(main, subtitle, extra = null) {
  return el("section", { class: "hero" }, el("div", {}, el("h1", {}, t(main)), paragraph(subtitle)), extra);
}
const dialogFocus = new DialogFocus(), dialogCancellation = new DialogCancellation();
function openDialog(content, cleanup = null, refresh = null, cancel = null) {
  dialogFocus.remember({ nested: $("dialog").open, activeElement: document.activeElement, scope: selected });
  closeDialog(false);
  dialogCleanup = cleanup;
  dialogRefresh = refresh;
  dialogCancellation.set(cancel);
  const dialog = $("dialog"), heading = content.querySelector("h2");
  dialog.classList.toggle("pairing", content.classList.contains("pair-device"));
  dialog.removeAttribute("aria-labelledby");
  dialog.removeAttribute("aria-label");
  if (heading) {
    heading.id ||= "dialog-heading";
    dialog.setAttribute("aria-labelledby", heading.id);
  } else dialog.setAttribute("aria-label", t("quietDialogTitle"));
  const actions = content.querySelector(":scope > .button-row");
  actions?.classList.add("dialog-actions");
  $("dialog-content").replaceChildren(content);
  dialog.showModal();
  dialog.scrollTop = 0;
}
function closeDialog(restoreFocus = true) {
  const cleanup = dialogCleanup;
  dialogCleanup = null;
  dialogRefresh = null;
  dialogCancellation.clear();
  cleanup?.();
  $("dialog").close();
  $("dialog-content").replaceChildren();
  if ($("notice").parentElement === $("dialog")) document.querySelector(".topbar").after($("notice"));
  if (restoreFocus) {
    const fallback = screen === "lists" && captureInput.isConnected ? captureInput : document.querySelector(".nav-button.active");
    dialogFocus.restore(fallback, selected);
  }
}
function finishTutorial() {
  tutorialSeen = true;
  completeTutorial(localStore());
  closeDialog();
}
function tutorialDialog() {
  let page = 0;
  const steps = ["Welcome", "List", "Review", "Import", "Shopping", "Share"];
  const symbols = ["✓", "+", "↻", "↓", "◷", "↗"];
  function draw() {
    const last = page === steps.length - 1;
    $("dialog-content").replaceChildren(
      el("section", { class: "tutorial" },
        el("div", { class: "tutorial-top" },
          el("img", { src: "/assets/mark.svg", alt: "", width: 40, height: 40 }),
          button(t("tutorialSkip"), finishTutorial, "text-button")),
        el("p", { class: "eyebrow" }, t("tutorialStep", { current: page + 1, total: steps.length })),
        el("progress", { class: "tutorial-progress", max: steps.length, value: page + 1,
          "aria-label": t("tutorialStep", { current: page + 1, total: steps.length }) }),
        page === 0 ? brandCollage("tutorial-collage") : el("div", { class: "tutorial-art", "aria-hidden": "true" }, symbols[page]),
        el("h2", { id: "tutorial-heading", tabindex: -1 }, t(`tutorial${steps[page]}Title`)),
        paragraph(`tutorial${steps[page]}Body`),
        paragraph(`tutorial${steps[page]}Hint`, "helper"),
        el("div", { class: "button-row tutorial-actions" },
          page ? button(t("tutorialBack"), () => { page = Math.max(0, page - 1); draw(); }) : null,
          button(t(last ? "tutorialFinish" : "tutorialNext"), () => {
            if (last) finishTutorial();
            else { page = Math.min(steps.length - 1, page + 1); draw(); }
          }, "primary")),
      ),
    );
    $("dialog").setAttribute("aria-labelledby", "tutorial-heading");
    $("dialog").removeAttribute("aria-label");
    $("tutorial-heading").focus();
  }
  openDialog(el("div"), () => { tutorialActive = false; });
  tutorialActive = true;
  draw();
}
function messageDialog(head, description, confirm, values = {}, cancel = closeDialog) {
  openDialog(el("form", {
    onsubmit: (event) => {
      event.preventDefault();
      closeDialog();
      act(confirm);
    },
  },
  el("h2", {}, t(head, values)),
  paragraph(description, "lede", values),
  el("div", { class: "button-row" },
    button(t("cancel"), cancel),
    el("button", { type: "submit", class: "primary" }, t("confirm")))), null, null, cancel);
}
async function localeLoad(language, active = () => true) {
  const response = await fetch(`/locales/${language}.json`, { credentials: "same-origin", cache: "no-cache", redirect: "error" });
  requireThat(response.ok);
  const next = await response.json();
  if (!active()) return;
  dictionary = next;
  locale = language;
  document.documentElement.lang = language;
  document.title = "Usuals";
  for (const n of document.querySelectorAll("[data-i18n]")) n.textContent = t(n.dataset.i18n);
  for (const n of document.querySelectorAll("[data-i18n-label]")) n.setAttribute("aria-label", t(n.dataset.i18nLabel));
  $("navigation").setAttribute("aria-label", t("navigation"));
}
function forgetDialog() {
  const user = account.user.id;
  try {
    const counts = localShoppingRecords(localStore(), user);
    messageDialog("forgetChoices", "forgetChoicesHelp", () => {
      if (account?.user.id !== user) return;
      localShoppingRecords(localStore(), user, true);
      reviewProgress = null;
      notice("choicesForgotten");
    }, counts, preferencesDialog);
  } catch (error) { closeDialog(); failure(error); }
}
function preferencesDialog() {
  const unread = whatsNewStatus.isUnread(latestUpdate);
  const canOpenWhatsNew = !connectionDone && !pendingConnect && (!invitation || invitation.state === "none") && !connectionApprovalPending();
  openDialog(el("div", {}, el("h2", {}, t("quietPreferences")),
    el("div", { class: "menu-actions" },
      button(t("appearance"), appearanceDialog),
      ...(account ? [button(t("notificationsTitle"), notificationsDialog), button(t("forgetChoices"), forgetDialog)] : []),
      button(`${t("language")} · ${locale.toUpperCase()}`, languageDialog),
      button(t("tutorialReplay"), tutorialDialog),
      canOpenWhatsNew ? button([t("whatsNewTitle"), unread ? el("span", { class: "whats-new-dot", "aria-hidden": "true" }) : null], () => {
        if (view !== "whats-new") whatsNewReturnView = view;
        view = "whats-new";
        closeDialog(false);
        clearNotice();
        render().then(() => $("whats-new-heading")?.focus()).catch(failure);
      }, "secondary", { "aria-label": unread ? t("whatsNewUnreadLabel") : null }) : null),
    paragraph("serverHeld", "helper"),
    el("div", { class: "button-row" }, button(t("close"), closeDialog))));
}
function updateWhatsNewCompactAction() {
  const action = $("whats-new-compact-action");
  const hadFocus = action === document.activeElement;
  action.hidden = !(account && store?.cursor && [...store.lists.values()].some((list) => !list.archived));
  if (action.hidden && hadFocus) $("whats-new-heading").focus();
}
function renderWhatsNew() {
  screen = "whats-new";
  whatsNewStatus.markSeen(latestUpdate);
  const back = button(`← ${t("quietPreferences")}`, () => {
    view = whatsNewReturnView;
    render().then(() => { $("preferences").focus(); preferencesDialog(); }).catch(failure);
  }, "text-button");
  const findCompact = button(t("whatsNewCompactAction"), () => {
    view = "list";
    render().then(() => {
      const menuButton = $("list-menu-button");
      if (menuButton) {
        menuButton.focus();
        listMenu(selected, { focusCompact: true });
      } else $("main").focus();
    }).catch(failure);
  }, "text-button", { id: "whats-new-compact-action" });
  const entry = (group, titleKey, body, action) => el("section", { class: "whats-new-entry" },
    group ? el("h2", { class: "eyebrow" }, t(group)) : null, el("h3", {}, t(titleKey)), paragraph(body, "helper"), action);
  $("content").replaceChildren(el("div", { class: "whats-new-page" },
    back, el("h1", { id: "whats-new-heading", tabindex: "-1" }, t("whatsNewTitle")),
    entry("whatsNewLatest", "whatsNewStoreTitle", "whatsNewStoreBody"),
    entry(null, "whatsNewAmountTitle", "whatsNewAmountBody"),
    entry(null, "whatsNewVariantsTitle", "whatsNewVariantsBody"),
    entry("whatsNewEarlier", "whatsNewAegeanTitle", "whatsNewAegeanBody"),
    entry(null, "whatsNewArtworkTitle", "whatsNewArtworkBody"),
    entry(null, "whatsNewAubergineTitle", "whatsNewAubergineBody"),
    entry(null, "whatsNewCompactTitle", "whatsNewCompactBody", findCompact),
    entry(null, "whatsNewNotificationsTitle", "whatsNewNotificationsBody")));
  updateWhatsNewCompactAction();
}
function clearActivity() {
  $("activity-notice").hidden = true;
  $("activity-notice").replaceChildren();
}
function showActivity(summary) {
  const messages = [];
  if (summary.items) messages.push(t(summary.items === 1 ? "notificationItemsOne" : "notificationItems", { count: summary.items }));
  if (summary.shops) messages.push(t(summary.shops === 1 ? "notificationShopsOne" : "notificationShops", { count: summary.shops }));
  $("activity-notice").replaceChildren(el("span", {}, messages.join(" ")),
    button(t("notificationDismiss"), clearActivity, "text-button"));
  $("activity-notice").hidden = false;
}
function notificationsDialog() {
  if (!notificationChoices) return;
  let settings = notificationChoices.read();
  const error = el("p", { class: "helper", role: "status" });
  const fields = {};
  const choice = (key, text) => {
    const input = fields[key] = el("input", { type: "checkbox", checked: settings[key], onchange: () => {
      try {
        settings = notificationChoices.configure({ [key]: input.checked });
        clearActivity();
        error.textContent = "";
      } catch {
        input.checked = settings[key];
        error.textContent = t("notificationStorageUnavailable");
      }
      fields.itemsAdded.disabled = fields.shopsFinished.disabled = !settings.enabled;
    } });
    return el("label", { class: "check-row notification-choice" }, input, t(text));
  };
  const choices = [choice("enabled", "notificationsEnabled"), choice("itemsAdded", "notificationsItems"), choice("shopsFinished", "notificationsShops")];
  fields.itemsAdded.disabled = fields.shopsFinished.disabled = !settings.enabled;
  openDialog(el("div", {}, el("h2", {}, t("notificationsTitle")), paragraph("notificationsHelp", "helper"),
    ...choices, error, el("div", { class: "button-row" }, button(t("close"), closeDialog))));
}
async function languageDialog() {
  let request = 0;
  const own = generation;
  try {
    const catalogs = availableLocales.map(code => [code, localeNames[code] ?? new Intl.DisplayNames([code], { type: "language" }).of(code)]);
    if (own !== generation) return;
    openDialog(el("div", {}, el("h2", {}, t("language")),
      el("div", { class: "locale-options" }, catalogs.map(([code, name]) => button(name, async event => {
        const node = event.currentTarget, token = ++request;
        const active = () => node.isConnected && own === generation && request === token;
        try {
          await localeLoad(code, active);
          if (!active()) return;
          try { localStorage.setItem("usuals-language", code); } catch {}
          clearNotice();
          closeDialog();
          await render();
        } catch (e) { if (active()) failure(e); }
      }, code === locale ? "primary" : "secondary"))),
      el("div", { class: "button-row" }, button(t("close"), closeDialog))));
  } catch (error) {
    if (own === generation) failure(error);
  }
}
function appearanceDialog() {
  const legacy = paragraph("palette_plum_current", "helper");
  legacy.hidden = palette !== "plum";
  const choices = palettes.map((id) => el("label", { class: "theme-choice" },
    el("input", { type: "radio", name: "palette", value: id, checked: id === palette,
      onchange: () => {
        palette = writePalette(id, localStore());
        legacy.hidden = true;
        applyAppearance();
      },
    }),
    el("span", { class: "theme-copy" }, el("strong", {}, t(`palette_${id}`)),
      el("span", {}, t(`palette_${id}_description`))),
    el("span", { class: "theme-swatches", "data-preview-palette": id, "aria-hidden": "true" },
      el("i"), el("i"), el("i")),
  ));
  const backgrounds = backgroundStyles.map((id) => {
    const key = `background_${id.replace("-", "_")}`;
    return el("label", { class: "theme-choice" },
      el("input", { type: "radio", name: "background-style", value: id, checked: id === backgroundStyle,
        onchange: () => {
          backgroundStyle = writeBackgroundStyle(id, localStore());
          applyAppearance();
        },
      }),
      el("span", { class: "theme-copy" }, el("strong", {}, t(key)),
        el("span", {}, t(`${key}_description`))),
      el("span", { class: "background-preview", "data-preview-background": id, "aria-hidden": "true" },
        id === "plain" ? null : brandCollage("", id), el("i"), el("i"), el("i")),
    );
  });
  openDialog(el("div", {},
    el("h2", {}, t("appearance")),
    el("fieldset", { class: "theme-options" },
      el("legend", { class: "helper" }, t("appearanceHint")), legacy, ...choices),
    el("fieldset", { class: "theme-options" },
      el("legend", {}, t("backgroundStyle")), paragraph("backgroundStyleHint", "helper"), ...backgrounds),
    el("div", { class: "button-row" }, button(t("close"), closeDialog)),
  ));
}
async function loadAccount() {
  const own = generation;
  const [configuration, me] = await Promise.all([api("/auth/config"), api("/api/me").then((value) => {
    requireThat(value.user && value.user.id && value.csrfToken);
    return value;
  }).catch((error) => {
    if (error.code !== "unauthenticated") throw error;
    return null;
  })]);
  if (own !== generation) return;
  config = configuration;
  account = me;
  if (config.emailInvitations) {
    try {
      if (pendingInvitationToken) { await invitations.capture(pendingInvitationToken); pendingInvitationToken = null; }
      invitation = await invitations.current();
      if (location.pathname === "/join" && invitation.state === "none") invitation = { state: "unavailable" };
    } catch (error) {
      if (error?.code === "invitation_unavailable") { invitation = { state: "unavailable" }; pendingInvitationToken = null; }
      else throw error;
    }
  }
  if (account && !feed) startLists();
  await render();
}
function welcome() {
  return el("section", { class: "welcome" },
    el("div", {},
      el("p", { class: "eyebrow" }, t("yourEveryday")),
      el("h1", {}, t("welcomeTitle")),
      paragraph("welcomeText"),
      el("div", { class: "welcome-actions" }, ...welcomeActions()),
      paragraph(config?.emailInvitations ? "emailSignInText" : config?.localEnabled ? "localSignInText" : "signInText", "helper"),
      paragraph(config?.directoryVisibility === "collaborators" ? "directoryCollaborators" : "directoryAll", "helper")),
    brandCollage("welcome-art"));
}
const connectionApprovalPending = () => account && pendingConnectionId && ticketPattern.test(pendingConnectionId);
async function render() {
  if (view === "admin" && !account?.user.admin) view = "list";
  const own = generation;
  screen = null;
  setSync(syncState);
  $("main").dataset.view = view;
  $("section-label").textContent = t(view === "admin" ? "admin" : view === "account" ? "account" : view === "whats-new" ? "whatsNewTitle" : "lists");
  const accountButton = document.querySelector('[data-view="account"]');
  const name = accountName(account?.user);
  accountButton.classList.toggle("named-account", !!name);
  accountButton.replaceChildren(
    el("span", { class: "nav-icon", "aria-hidden": "true" }, "○"),
    el("span", { class: "nav-account-copy" },
      name ? el("span", { class: "nav-account-name" }, name) : null,
      el("span", { class: "nav-account-label" }, t("account"))));
  accountButton.title = name ? `${name} · ${location.host}` : t("account");
  for (const n of document.querySelectorAll(".nav-button[data-view]")) {
    n.classList.toggle("active", n.dataset.view === view);
    if (n.dataset.view === view) n.setAttribute("aria-current", "page");
    else n.removeAttribute("aria-current");
  }
  let adminButton = document.querySelector('.nav-button[data-view="admin"]');
  if (account?.user.admin && !adminButton) {
    adminButton = el("button", { type: "button", class: "nav-button", "data-view": "admin" },
      el("span", { class: "nav-icon", "aria-hidden": "true" }, "✧"), el("span", { "data-i18n": "admin" }, t("admin")));
    $("navigation").append(adminButton);
  }
  if (!account?.user.admin) adminButton?.remove();
  if (connectionDone) {
    $("content").replaceChildren(title("connectionApproved", "connectionReturn"),
      el("div", { class: "button-row" }, el("a", { class: "primary", href: "usuals://connected" }, t("returnToUsuals")),
        button(t("close"), () => { connectionDone = false; render().catch(failure); })));
    return;
  }
  if (pendingConnect) {
    $("content").replaceChildren(connectLanding());
    return;
  }
  if (invitation && invitation.state !== "none") {
    $("content").replaceChildren(invitationLanding());
    return;
  }
  if (connectionApprovalPending()) {
    await renderConnectionApproval(own, pendingConnectionId);
    return;
  }
  if (view === "whats-new") return renderWhatsNew();
  if (!account) {
    $("content").replaceChildren(welcome());
    return;
  }
  if (view === "account") return renderAccount(own);
  if (view === "admin") return renderAdmin(own);
  screen = "lists";
  renderLists();
}
const listName = (list) => list.projection.name || t("untitledList");
function invitationLanding() {
  const state = invitation.state;
  const dismiss = async () => { await invitations.dismiss(); invitation = null; history.replaceState(null, "", "/"); };
  const join = () => act(async () => {
    let result;
    try { result = await invitations.accept(); }
    catch (error) {
      if (error?.code === "reauthentication_required") invitation = { state: "reauthenticate" };
      else if (error?.code === "invitation_unavailable") invitation = { state: "unavailable" };
      else throw error;
      return;
    }
    if (result.list) { store.put(result.list); selected = result.list.id; }
    await dismiss(); finishTutorial();
    notice("invitationJoined");
  });
  const switchAccount = () => act(async () => {
    const result = await api("/auth/switch", { method: "POST", body: {}, csrf: account.csrfToken });
    location.assign(result.url);
  });
  const content = [el("h1", {}, t(state === "unavailable" ? "invitationUnavailable" : "invitationTitle"))];
  if (state === "signin") content.push(paragraph("invitationIntro"), el("div", { class: "button-row" },
    config.registrationPath ? el("a", { class: "primary", href: config.registrationPath }, t("createAccountToJoin")) : null,
    el("a", { class: config.registrationPath ? "secondary" : "primary", href: "/auth/login?fresh=true" }, t("emailSignIn"))));
  else if (state === "ready") content.push(paragraph("invitationReady", "lede", { name: invitation.inviter || t("inviteSomeone") }),
    button(t("joinList"), join, "primary"));
  else if (state === "wrong_account") content.push(paragraph("invitationWrongAccount"), button(t("switchAccount"), switchAccount, "primary"));
  else if (state === "reauthenticate") content.push(paragraph("invitationReauthenticate"),
    el("a", { class: "primary", href: "/auth/login?fresh=true" }, t("verifyAndContinue")));
  else if (state === "accepted") content.push(button(t("openInvitationList"), () => act(async () => {
    if (invitation.listId) selected = invitation.listId;
    await dismiss(); finishTutorial();
  }), "primary"));
  else content.push(paragraph("invitationUnavailableText"));
  content.push(el("div", { class: "button-row" }, button(t("backToLists"), () => act(dismiss), "text-button")));
  return el("section", { class: "paper account-settings" }, ...content);
}
// The capture field survives re-rendering, so a change arriving from the phone never eats what is being typed.
const captureInput = el("input", { id: "capture-name", type: "text", maxlength: 1000, autocomplete: "off", required: true });
// Whether the Archived area is open survives re-rendering too.
let archivedOpen = false;
const pickedOpen = new Map();
const captureRequests = new CaptureRequests();
const variants = new Map();
let captureScope = null, lastFinish = null, checks = new CheckQueue();
let reviewProgress = null;
const shoppingModes = new Map(), storeFilters = new Map();
const choices = (id) => new ShoppingChoices(localStore(), `${account.user.id}:${id}`);
function pausedKeys(id) {
  const aliases = store.lists.get(id)?.projection.aliases ?? {};
  return choices(id).paused(Date.now()).map(key => canonical(key, aliases));
}
function toggleShopping(id) {
  clearNotice();
  if (shoppingModes.has(id)) shoppingModes.delete(id); else shoppingModes.set(id, new ShoppingBaseline(listRows(store.lists.get(id).projection)));
  closeDialog(); render().catch(failure);
}
function archivedRow(list) {
  const values = { name: listName(list) };
  return el("li", { class: "item" },
    el("div", { class: "item-info" }, el("div", { class: "item-name" }, values.name),
      archivedAction(list) === "leave" ? el("div", { class: "item-meta" }, t("archivedByOwner")) : null),
    archivedAction(list) === "leave"
      ? button(t("leaveList"), () => messageDialog("leaveListTitle", "leaveListText", () => lists.leave(list.id, account.user.id), values),
        "danger", { "aria-label": t("leaveListName", values) })
      : button(t("restoreList"), () => act(async () => { await lists.archive(list.id, false); selected = list.id; if ($("dialog").open) closeDialog(); }),
        "secondary", { "aria-label": t("restoreListName", values) }));
}
function archivedArea(archived) {
  if (!archived.length) return null;
  return el("section", { class: "paper archived" },
    el("details", { open: archivedOpen || null, ontoggle: (event) => { archivedOpen = event.target.open; } },
      el("summary", {}, t("archivedLists", { count: archived.length })),
      el("ul", { class: "items" }, archived.map(archivedRow))));
}
function syncDetails() {
  openDialog(el("div", {}, el("h2", {}, t("syncDetails")),
    el("p", { "data-sync-details": "", role: "status" }, t(syncState || "synced")), paragraph("serverHeld", "helper"),
    el("div", { class: "button-row" }, button(t("close"), closeDialog))));
}
$("sync-status").addEventListener("click", syncDetails);
function listSyncLabel() {
  return el("button", { type: "button", class: "sync-status list-sync", "data-sync-status": "", "data-sync-state": syncState,
    "aria-haspopup": "dialog", "aria-label": `${t("syncDetails")}: ${t(syncState || "synced")}`, onclick: syncDetails }, el("span", { class: "sync-glyph", "aria-hidden": "true" }, syncIcon(syncState)));
}
function renderLists() {
  const focusId = document.activeElement?.id;
  const priorChecks = [...document.querySelectorAll("button.check")].map(node => node.id);
  if (!store.cursor || (store.hasMore && selected && !store.lists.has(selected))) {
    $("content").replaceChildren(title("listTitle", "listSubtitle"), listSyncLabel(), loadingAppearance());
    return;
  }
  const { active, archived, selected: shown } = arrange(store.lists.values(), selected, listName, locale);
  selected = shown;
  if (reviewProgress?.listId !== shown) reviewProgress = null;
  if (new URL(location.href).searchParams.get("list") !== selected) saveNavigation(true);
  if (!active.length) {
    $("content").replaceChildren(title("listTitle", "listSubtitle"), listSyncLabel(), el("div", {},
      el("section", { class: "paper empty" },
        brandCollage("empty-collage"),
        ...(archived.length ? [paragraph("allListsArchived")] : [el("h2", {}, t("firstListTitle")), paragraph("firstListText")]),
        button(t("newList"), newListDialog, "primary")),
      archivedArea(archived)));
    return;
  }
  const list = store.lists.get(selected), id = list.id, allItems = listRows(list.projection),
    items = allItems.filter((row) => !storeFilters.get(id) || row.facts.store === storeFilters.get(id)),
    needed = items.filter((r) => !isChecked(r)), picked = items.filter(isChecked);
  const shopping = shoppingModes.has(id);
  const baseline = shoppingModes.get(id);
  for (const row of picked) baseline?.mark(row);
  const late = baseline?.additions(needed) ?? [];
  const order = storeFilters.get(id) ? aisleOrder(choices(id).read().routes, storeFilters.get(id)) : categories;
  $("main").dataset.shopping = String(shopping);
  if (captureScope !== id) {
    captureScope = id;
    captureInput.value = captureRequests.pending(id) ?? "";
  }
  const focused = document.activeElement === captureInput;
  captureInput.placeholder = t("addPlaceholder");
  captureInput.setAttribute("aria-label", t("addPlaceholder"));
  const uncertain = captureRequests.pending(id);
  const submit = el("button", { type: "submit" });
  const retry = button(t("retryCapture"), () => addText(captureRequests.pending(id)));
  const updateSubmit = () => {
    const same = !!uncertain && captureInput.value.trim() === uncertain;
    submit.setAttribute("aria-label", t(same ? "retryCapture" : "add"));
    submit.textContent = t(same ? "retryCapture" : "quietAdd");
    retry.hidden = same;
  };
  captureInput.oninput = updateSubmit;
  updateSubmit();
  const capture = el("form", { class: "capture", onsubmit: event => {
    event.preventDefault();
    addText(captureInput.value.trim());
  } }, el("label", { for: captureInput.id, class: "visually-hidden" }, t("addPlaceholder")),
    captureInput, submit);
  function addText(text) {
    if (!text) return;
    if (busy) return;
    if (!parseCapture) {
      notice("captureWaiting");
      const own = generation;
      languagePacks().then(() => {
        if (own === generation && selected === id && captureInput.isConnected && captureInput.value.trim() === text) captureInput.form?.requestSubmit();
      }).catch(() => { if (own === generation && selected === id && captureInput.isConnected) notice("captureUnavailable", true); });
      return;
    }
    // Like the app: "2 bananas" is Bananas ×2 and "milk and eggs" is two rows, all sent as one change.
    const rejected = [];
    const items = text.length > 1000 ? [] : parseCapture(text, rejected)
      .map((item) => ({ ...item, quantity: item.quantity == null ? null : decimal(item.quantity), rawText: text }));
    if (!items.length) {
      notice("invalidName", true);
      return;
    }
    const remainder = rejected.join(", ");
    const own = generation;
    const editing = captureInput.value.trim() === text;
    if (editing) captureInput.value = remainder;
    if (uncertain) {
      retry.disabled = true;
      capture.parentNode?.querySelector(".capture-request-retry")?.setAttribute("hidden", "");
    }
    act(async () => {
      try {
        const current = store.lists.get(id);
        requireThat(current, "not_found");
        const reply = await captureRequests.send(lists, current, text, items, Date.now());
        if (generation !== own) return;
        const ordinary = collectVariants(variants, reply);
        if (selected === id) {
          report(ordinary);
          if (remainder && !problem(ordinary)) notice("captureIncomplete", true);
        }
      } catch (error) {
        if (generation === own && selected === id) {
          if (editing && captureInput.value === remainder) captureInput.value = text;
          if (screen === "lists") renderLists();
        }
        throw error;
      }
    });
  }
  const section = (label, rows, category = null) => {
    const heading = `section-${category ?? "needed"}`;
    return [
      el("div", { class: "list-section-label", id: heading, role: "heading", "aria-level": "2", "data-category": category },
        category ? el("span", { class: "category-icon" }, icon(category, 18)) : null,
        el("span", { class: "section-name" }, label),
        el("span", { class: "list-accent-count", "data-list-color": listColor(list.projection) }, rows.length)),
      el("ul", { class: "items", "aria-labelledby": heading }, rows.map((r) => itemNode(id, r))),
    ];
  };
  const preferenceIndex = preferenceKeys(list.projection);
  const preferences = row => {
    const key = itemKey(row.facts, list.projection.aliases);
    return list.projection.preferences?.[preferenceIndex.get(key) ?? key];
  };
  const neededSections = !needed.length ? [] : classify
    ? groupByCategory(needed, (row) => classify(row.facts.name, preferences(row)?.category), order)
      .flatMap(([category, rows]) => section(t(`category${category}`), rows, category))
    : section(t("toPickUp"), needed);
  const people = access(list, account.user.id);
  const totalPicked = allItems.filter(isChecked).length;
  const pickedSection = totalPicked ? el("section", { class: "picked-section" },
    !picked.length ? null : el("details", { open: pickedOpen.get(id) || null, ontoggle: (event) => { pickedOpen.set(id, event.target.open); } },
      el("summary", {}, t("quietPicked", { count: picked.length })),
      el("ul", { class: "items" }, picked.map((r) => itemNode(id, r)))),
    finishControl(id, false).group) : null;
  const pendingVariants = [...variants.values()].filter(entry => entry.listId === id);
  const paper = el("section", { class: "paper list-paper", "aria-label": listName(list) },
    shopping ? null : capture,
    pendingVariants.length ? el("div", { class: "capture-retry", role: "status" },
      paragraph("conflict_variant", "helper"),
      button(t("variantReview", { count: pendingVariants.length }), () => { if (!busy) variantDialog(id); })) : null,
    !shopping && uncertain ? el("div", { class: "capture-retry capture-request-retry" },
      paragraph("captureUncertain", "helper"), el("p", {}, uncertain), retry,
      button(t("dismissRetry"), () => { captureRequests.discard(id); renderLists(); }, "text-button")) : null,
    late.length ? button(t("lateItems", { count: late.length }), () => {
      const row = late[0];
      baseline.mark(row);
      renderLists();
      $("check-" + row.id)?.focus();
    }, "secondary late-additions") : null,
    ...neededSections,
    pickedSection,
    finishFeedback(id),
    ...(!items.length ? [el("div", { class: "empty" },
      brandCollage("empty-collage"),
      el("h2", {}, t(storeFilters.get(id) ? "filterEmpty" : "emptyTitle", { store: storeFilters.get(id) })),
      storeFilters.get(id) ? el("div", {}, paragraph("filterElsewhere", "helper", { count: allItems.length }), button(t("clearFilter"), () => { storeFilters.delete(id); renderLists(); })) : paragraph(shopping ? "emptyShopping" : "emptyText"))] : []),
    el("progress", { class: "visually-hidden", value: picked.length, max: Math.max(items.length, 1), "aria-label": t("pickedUp") }));
  replace($("content"),
    el("section", { class: "list-heading" },
      brandCollage("list-heading-collage"),
      el("div", { class: "list-title-row" },
        el("h1", {}, el("button", { type: "button", class: "list-title-trigger", id: "list-switcher", onclick: listPickerDialog,
          "aria-haspopup": "dialog", "aria-label": t("quietChangeListFor", { name: listName(list) }) },
          el("span", { class: "list-title-name", "data-list-color": listColor(list.projection) }, listName(list)), el("span", { class: "list-chevron", "aria-hidden": "true" }, icon("chevron")))),
        el("div", { class: "list-shortcuts" },
          listSyncLabel(),
          shopping ? null : button(icon("replay"), () => reviewDialog(id), "list-shortcut", { "aria-label": t("reviewTitle"), title: t("reviewTitle"), id: "review-shortcut" }),
          button(icon("history"), () => historyDialog(id), "list-shortcut", { "aria-label": t("historyTitle"), title: t("historyTitle"), id: "history-shortcut" }),
          button(icon("more"), () => listMenu(id), "list-shortcut", { id: "list-menu-button", "aria-haspopup": "dialog",
            "aria-label": t("quietListOptionsFor", { name: listName(list) }), title: t("quietListOptions") }))),
      el("p", { class: "list-summary" }, el("span", {}, t("itemCount", { count: (shopping ? needed : allItems.filter((row) => !isChecked(row))).length }) + (shopping && storeFilters.get(id) ? " · " + storeFilters.get(id) : "")),
        el("span", {}, t(people.length > 1 ? "sharedTitle" : "justYou")))),
    shopping ? el("div", { class: "shopping-banner" }, el("span", {}, t("shoppingMode")), button(t("shoppingStop"), () => toggleShopping(id), "text-button")) : null,
    storeFilter(id, allItems),
    el("div", { class: "list-layout" }, el("div", {}, paper, archivedArea(archived))));
  if (lastFinish?.listId === id && lastFinish.reveal) {
    lastFinish.reveal = false;
    $("finish-undo")?.scrollIntoView({ block: "nearest" });
  }
  if (focused) captureInput.focus({ preventScroll: true });
  else if (focusId) {
    const usable = node => node && !node.disabled && !node.closest("details:not([open])");
    const previousIndex = priorChecks.indexOf(focusId);
    const candidates = [...document.querySelectorAll("button.check")].filter(usable);
    const next = usable($(focusId)) ? $(focusId) : previousIndex >= 0 ? candidates[Math.min(previousIndex, candidates.length - 1)] ?? $("list-switcher") : null;
    next?.focus({ preventScroll: true });
  }
}
function listPickerDialog() {
  const { active, archived } = arrange(store.lists.values(), selected, listName, locale);
  openDialog(el("div", {}, el("h2", {}, t("quietChooseList")),
    el("div", { class: "list-choices" }, active.map((list) =>
      button([el("span", { class: "list-color-dot", "data-list-color": listColor(list.projection), "aria-hidden": "true" }), listName(list)], () => {
        selected = list.id;
        saveNavigation();
        closeDialog(false); clearNotice();
        render().then(() => dialogFocus.restore($("list-switcher"))).catch(failure);
      }, `list-choice${list.id === selected ? " active" : ""}`, { "aria-pressed": list.id === selected }))),
    archivedArea(archived),
    el("div", { class: "button-row" }, button(t("close"), closeDialog), button(t("newList"), newListDialog, "primary"))));
}
/**
 * Shows what the server recorded for this change: a conflict or a rejection, in the projection's own terms.
 * `line` is the error text of the form that sent it: while that is open it says so there, instead of a notice.
 */
function report(reply, line = null) {
  const issue = problem(reply), key = dictionary[issue] ? issue : "conflict_stale";
  if (!issue) clearNotice();
  else if (line?.isConnected) line.textContent = t(key);
  else notice(key, true);
  return reply;
}
const change = async (listId, kind, payload, line = null) => report(await lists.apply(listId, kind, payload), line);
function storeFilter(listId, items) {
  const stores = [...new Set(items.map((row) => row.facts.store).filter(Boolean))].sort((a, b) => a.localeCompare(b, locale));
  if (!stores.length && !storeFilters.get(listId)) return null;
  const selector = el("select", { id: "store-filter", class: "field", onchange: (event) => {
    storeFilters.set(listId, event.target.value || null); render().catch(failure);
  } }, el("option", { value: "" }, t("allStores")),
  ...[...new Set([...stores, storeFilters.get(listId)].filter(Boolean))].map((name) => el("option", { value: name }, name)));
  selector.value = storeFilters.get(listId) ?? "";
  return el("div", { class: "store-filter" }, el("label", { for: "store-filter" }, t("store")), selector,
    selector.value ? button(t("aisles"), () => aisleDialog(listId, selector.value), "text-button") : null);
}
function aisleDialog(listId, shop) {
  const saved = choices(listId);
  let order = aisleOrder(saved.read().routes, shop);
  const body = el("div");
  function draw(focus) {
    body.replaceChildren(...order.map((category, index) => {
      const name = t("category" + category);
      const move = (offset, action, label) => button(label, () => {
        order.splice(index + offset, 0, ...order.splice(index, 1));
        draw(category);
      }, "text-button", { disabled: !order[index + offset] || null, "aria-label": t(action, { name }) });
      return el("div", { class: "favorite-row", id: "aisle-" + category, tabindex: "-1" },
        el("span", { class: "item-name" }, name), move(-1, "aisleUp", "↑"), move(1, "aisleDown", "↓"));
    }));
    if (focus) $("aisle-" + focus)?.focus();
  }
  openDialog(el("div", {}, el("h2", {}, t("aisles") + " · " + shop), paragraph("localOnly", "helper"), body,
    el("div", { class: "button-row" },
      button(t("aisleReset"), () => { order = [...categories]; draw(); }, "text-button"),
      button(t("cancel"), closeDialog),
      button(t("save"), () => {
        try {
          saved.write(value => ({ ...value, routes: [...(value.routes ?? []).filter(([s]) => s !== shop),
            ...(order.every((c, i) => categories[i] === c) ? [] : [[shop, order]])] }));
          closeDialog(); renderLists();
        } catch (error) { closeDialog(); failure(error); }
      }, "primary"))));
  draw();
}
async function reuseItems(listId, items, status) {
  const own = generation;
  const tell = (key, error = false, values = {}) => {
    if (own !== generation || selected !== listId) return;
    if (status?.isConnected && $("dialog").open) {
      status.className = error ? "dialog-error" : "helper";
      status.textContent = t(key, values);
    } else notice(key, error, values);
  };
  if (status) status.textContent = "";
  try {
    const current = store.lists.get(listId);
    requireThat(current, "not_found");
    const payloads = addAgain(current.projection, items, Date.now());
    if (!payloads.length) return tell("alreadyOnList");
    const reply = await lists.send(listId, payloads.map(payload => intent(listId, "reuse", payload)));
    const issue = problem(reply);
    if (issue) return tell(dictionary[issue] ? issue : "conflict_stale", true);
    const count = reply.results.filter(result => result.outcome === "applied").length;
    tell(count ? "itemsReused" : "alreadyOnList", false, { count });
  } catch (error) {
    if (error?.code === "unauthenticated") throw error;
    tell(dictionary[error?.code] ? error.code : "serverUnavailable", true);
  }
}
function shopDescription(projection, trip, date) {
  const full = historyTrips(projection).find(value => value.id === trip.id) ?? trip;
  return [date.format(trip.closedAt), t(full.items.length === 1 ? "historyItemCountOne" : "historyItemCount",
    { count: full.items.length }), ...full.items.slice(0, 2).map(item => item.name)].join(" · ");
}
function historyDialog(listId, query = "", target = null) {
  const status = el("p", { role: "status", class: "helper" });
  const owner = account?.user.id;
  const current = () => account?.user.id === owner ? store?.lists.get(listId) : null;
  const stats = shoppingStatsSection({ el, t, locale }), expanded = new Set();
  let first = true, limit = 30;
  const search = el("input", { id: "history-search", class: "field", type: "search", value: query, placeholder: t("historySearch"), oninput: () => { limit = 30; draw(); } });
  const results = el("div", { class: "history-trips" });
  const date = new Intl.DateTimeFormat(locale, { dateStyle: "medium" });
  function draw() {
    const focusId = document.activeElement?.id;
    const list = current();
    stats.update(list?.projection ?? {}, Date.now());
    const trips = list ? historyTrips(list.projection, search.value) : [];
    if (first && trips.length) {
      const index = Math.max(0, trips.findIndex(trip => trip.id === target));
      limit = Math.max(limit, index + 1);
      expanded.add(trips[index].id); first = false;
    }
    const entries = trips.slice(0, limit).map(trip => {
      const summary = el("summary", { id: `trip-${trip.id}`, tabindex: 0 }, date.format(trip.closedAt),
        el("span", { class: "helper" }, t(trip.items.length === 1 ? "historyItemCountOne" : "historyItemCount", { count: trip.items.length })));
      const body = el("div");
      const details = el("details", { class: "history-trip", open: expanded.has(trip.id) || null }, summary, body);
      function mount() {
        if (!details.open) { expanded.delete(trip.id); body.replaceChildren(); return; }
        expanded.add(trip.id);
        body.replaceChildren(el("ul", { class: "items" }, trip.items.map((item, index) => el("li", { class: "item history-item" },
          el("div", { class: "item-info" }, el("span", { class: "item-name" }, item.name),
            item.quantity == null ? null : el("span", { class: "item-meta" }, quantityText(item))),
          button(t("quietAdd"), () => act(() => reuseItems(listId, [item], status)), "text-button", { id: `trip-add-${trip.id}-${index}`, "aria-label": t("addNamed", { name: item.name }) })))),
          el("div", { class: "button-row" }, button(t("historyAddThese"), () => act(() => reuseItems(listId, trip.items, status)), "secondary", { id: `trip-all-${trip.id}`, disabled: !trip.items.length || null }),
            button(t("historyDelete"), () => deleteShopDialog({ el, button, t, openDialog, closeDialog,
              date: shopDescription(current().projection, trip, date), exists: () => !!current()?.projection.trips?.[trip.id],
              back: () => { if (current()) historyDialog(listId, search.value); else closeDialog(); },
              remove: async () => {
                const info = await api("/v1/capabilities", { status: [200, 404] });
                if (!info.historyDeletion) return "unsupported";
                requireThat(current(), "not_found");
                const reply = await lists.apply(listId, "delete_trip", { tripId: trip.id });
                return problem(reply) ? "failed" : "deleted";
              } }), "danger", { id: `trip-delete-${trip.id}` })));
      }
      details.addEventListener("toggle", mount);
      if (details.open) mount();
      return details;
    });
    const noMatch = !!Object.keys(list?.projection.purchases ?? {}).length && !entries.length;
    results.replaceChildren(...(entries.length ? entries : [paragraph(noMatch ? "historyNoMatch" : "historyEmpty", "helper")]),
      ...(noMatch ? [button(t("clearSearch"), () => { search.value = ""; draw(); search.focus(); })] : []),
      ...(trips.length > limit ? [button(t("historyMore"), () => {
        const next = trips[limit]?.id;
        limit += 30; draw();
        ($("trip-" + next) ?? search).focus();
      }, "secondary", { id: "history-more" })] : []));
    if (focusId && focusId !== search.id) ($(focusId) ?? results.querySelector("summary") ?? search).focus({ preventScroll: true });
  }
  openDialog(el("div", {}, el("h2", {}, t("historyTitle")), stats.element,
    el("label", { for: search.id, class: "label" }, t("historySearch")), search, results,
    el("div", { class: "button-row" }, status, button(t("exportCsv"), () => {
      if (current()) downloadPurchases(current().projection);
    }, "text-button"), button(t("close"), closeDialog))), null, draw);
  draw();
  if (target) $("trip-" + target)?.focus();
}
function eligibleReview(listId, projection, now) {
  const { muted, pauses = [] } = choices(listId).read();
  return reviewCandidates(projection, now, [...muted, ...pauses.filter(p => p.until > now).map(p => p.key)]);
}
function reviewDialog(listId, resume = null) {
  const startedAt = Date.now(), list = store.lists.get(listId);
  if (!list) return;
  if (resume === null && reviewProgress?.listId === listId)
    return openDialog(el("div", {}, el("h2", {}, t("reviewTitle")),
      el("div", { class: "button-row" },
        button(t("cancel"), closeDialog),
        button(t("restartReview"), () => reviewDialog(listId, false)),
        button(t("resumeReview"), () => reviewDialog(listId, true), "primary"))));
  const visited = resume && reviewProgress?.listId === listId ? reviewProgress.visited : new Set();
  reviewProgress = null;
  const queue = eligibleReview(listId, list.projection, startedAt).filter(item => !visited.has(item.key));
  const session = { cursor: 0, limit: Math.min(10, queue.length), added: 0, last: null, busy: false, problem: null };
  const content = el("div", { class: "review-dialog" }, el("h2", {}, t("reviewTitle")));
  let active = true, displayedKey;
  function draw() {
    if (!active) return;
    const focusId = content.contains(document.activeElement) ? document.activeElement.id : null;
    if (!session.busy) {
      const current = store.lists.get(listId);
      const eligible = new Map(current ? eligibleReview(listId, current.projection, Date.now()).map(item => [item.key, item]) : []);
      while (session.cursor < session.limit && !eligible.has(queue[session.cursor].key)) session.cursor++;
      if (session.cursor < session.limit) queue[session.cursor] = eligible.get(queue[session.cursor].key);
    }
    const candidate = session.cursor < session.limit ? queue[session.cursor] : null;
    const amount = candidate?.hint;
    const date = el("input", { type: "date", class: "field", id: "pause-until", required: true });
    const previousDate = displayedKey === candidate?.key ? content.querySelector("#pause-until") : null;
    displayedKey = candidate?.key;
    if (previousDate) date.value = previousDate.value;
    const pause = () => {
      const until = new Date(date.value + "T00:00:00").getTime();
      if (!(until > Date.now())) { date.setCustomValidity(t("futureDate")); date.reportValidity(); return; }
      run("pause", { until });
    };
    date.oninput = () => date.setCustomValidity("");
    const choiceButton = (label, action, kind = "secondary", attributes = {}) => button(label, action, kind, { disabled: session.busy || null, ...attributes });
    replace(content, el("h2", { id: "dialog-heading" }, t("reviewTitle")),
      candidate ? el("div", { class: "review-card", "aria-live": "polite" },
        paragraph("reviewProgress", "helper", { current: session.cursor + 1, total: session.limit }),
        el("h3", {}, candidate.name), paragraph(startedAt - candidate.boughtAt < 2 * DAY ? "reviewBoughtAgoOne" : "reviewBoughtAgo", "helper", { count: Math.max(1, Math.floor((startedAt - candidate.boughtAt) / DAY)) }),
        paragraph(candidate.windowSize === 1 ? "reviewFrequencyOne" : "reviewFrequency", "helper", { count: candidate.shopCount, total: candidate.windowSize }),
        el("div", { class: "button-row" }, choiceButton(t("reviewSkip"), () => run("skip"), "secondary", { id: "review-skip" }),
          amount ? choiceButton(t("addNamed", { name: quantityText(amount) }), () => run("amount", amount), "secondary", { id: "review-amount" }) : null,
          choiceButton(t("quietAdd"), () => run("add"), "primary", { id: "review-add", "aria-label": t("addNamed", { name: candidate.name }) })),
        el("details", { open: previousDate?.closest("details")?.open || null }, el("summary", {}, t("quietItemActions")), choiceButton(t("reviewMute"), () => run("mute"), "text-button"),
          el("label", { class: "label", for: date.id }, t("pauseUntil")), date,
          choiceButton(t("pauseItem"), pause, "text-button"), paragraph("localOnly", "helper")))
        : el("div", { "aria-live": "polite" }, paragraph(queue.length ? session.added === 1 ? "reviewAddedOne" : "reviewAdded" : "reviewEmpty", "lede", { count: session.added })),
      session.problem ? el("p", { class: "dialog-error", role: "alert" }, t(session.problem)) : null,
      session.last ? choiceButton(t("reviewUndo"), () => run("undo"), "text-button", { id: "review-undo" }) : null,
      !candidate && session.limit < queue.length ? choiceButton(t("reviewMore"), () => {
        session.limit = Math.min(queue.length, session.limit + 10); session.last = null; draw();
      }) : null,
      el("div", { class: "button-row dialog-actions" }, choiceButton(t("reviewBack"), closeDialog, "secondary", { id: "review-back" })));
    if (focusId && !session.busy) {
      const target = $(focusId);
      (target && !target.disabled ? target : $("review-back"))?.focus({ preventScroll: true });
    }
  }
  async function send(kind, payload) {
    const reply = await lists.apply(listId, kind, payload);
    // While it is open, this dialog explains a problem itself.
    return active && problem(reply) ? reply : report(reply);
  }
  async function run(action, option) {
    if (busy || session.busy) return;
    const candidate = queue[session.cursor];
    const actionFocus = document.activeElement?.id;
    session.busy = true; session.problem = null; draw();
    await act(async () => {
      try {
        const supportsPack = (action === "add" || action === "amount") && (await instanceInfo()).occasionPacks === true;
        const current = store.lists.get(listId);
        requireThat(current, "not_found");
        if (action === "undo") {
          const last = session.last;
          if (!last) return;
          if (last.row) {
            const row = unchangedRow(current.projection, last.row);
            if (!row) { session.last = null; session.problem = "reviewUndoChanged"; return; }
            const reply = await send("delete", guardedRemoval(row, Date.now()));
            if (problem(reply)) { session.last = null; session.problem = "reviewUndoChanged"; return; }
            session.added--;
          }
          session.cursor = last.index; session.last = null;
        } else if (action === "skip") {
          session.last = { index: session.cursor }; session.cursor++;
        } else {
          const fresh = eligibleReview(listId, current.projection, Date.now()).find(item => item.key === candidate.key);
          if (!fresh) return;
          if (action === "pause") {
            choices(listId).write(value => ({ ...value, pauses: [
              ...(value.pauses ?? []).filter(entry => entry.until > Date.now() && entry.key !== candidate.key),
              { key: candidate.key, until: option.until }] }));
            session.last = null;
          } else if (action === "mute") {
            choices(listId).write((value) => ({ ...value, muted: [...new Set([...value.muted, candidate.key])].slice(-500) }));
            session.last = null;
          } else {
            if (action === "amount" && (fresh.hint?.quantity !== option.quantity || fresh.hint.unit !== option.unit)) {
              session.problem = "reviewUndoChanged"; return;
            }
            const [payload] = addAgain(current.projection,
              [{ name: fresh.name, key: fresh.key, gtin: fresh.gtin, ...option }], Date.now(), true);
            if (!payload) return;
            const reply = await send(supportsPack ? "pack" : "reuse", { ...payload, fromSuggestion: true });
            const issue = problem(reply);
            if (issue) { session.problem = dictionary[issue] ? issue : "serverUnavailable"; return; }
            const row = reply.list.projection.rows[payload.proposedId];
            session.last = row?.lifecycle === reply.intent.id ? { index: session.cursor, row } : null;
            if (session.last) session.added++;
          }
          session.cursor++;
        }
      } catch (error) {
        session.problem = dictionary[error?.code] ? error.code : "serverUnavailable";
        if (!active || error?.code === "unauthenticated") throw error;
      } finally {
        session.busy = false; draw();
        if (active && actionFocus) ($(actionFocus) ?? $("review-back"))?.focus({ preventScroll: true });
      }
    });
  }
  const own = generation;
  openDialog(content, () => {
    active = false;
    if (generation === own && selected === listId && session.cursor && session.cursor < queue.length) {
      reviewProgress = { listId, visited: new Set([...visited, ...queue.slice(0, session.cursor).map(item => item.key)]) };
    }
  }, draw);
  draw();
}
function favoriteText(item) {
  return [item.name, item.quantity == null ? null : quantityText(item), item.store].filter(Boolean).join(" · ");
}
function saveFavorite(listId, row) {
  const aliases = store.lists.get(listId).projection.aliases;
  const key = itemKey(row.facts, aliases);
  const local = choices(listId);
  const previous = local.read().favorites.find(item => itemKey(item, aliases) === key);
  const next = { key: previous?.key ?? key, name: row.facts.name, quantity: row.facts.quantity ?? null,
    unit: row.facts.unit ?? null, gtin: row.facts.gtin ?? null, store: row.facts.store ?? null };
  function save() {
    local.write(value => {
      const current = value.favorites.find(item => itemKey(item, aliases) === key);
      requireThat(JSON.stringify(current) === JSON.stringify(previous), "conflict_stale");
      return { ...value, favorites: previous ? value.favorites.map(item => item === current ? next : item)
        : [...value.favorites, next].slice(-500) };
    });
    closeDialog(); notice("favoriteSaved");
  }
  if (!previous) return save();
  if (Object.keys(next).every(field => (previous[field] ?? null) === next[field])) {
    closeDialog(); notice("alreadyFavorite"); return;
  }
  messageDialog("replaceFavorite", "favoriteChange", save, { before: favoriteText(previous), after: favoriteText(next) });
}
function packsDialog(listId) {
  const owner = account?.user.id;
  occasionPacksDialog({ el, button, t, quantityText, openDialog, closeDialog, choices: choices(listId), act,
    projection: () => account?.user.id === owner ? store?.lists.get(listId)?.projection : null,
    add: async (items) => {
      const info = await api("/v1/instance");
      if (!info.occasionPacks) return false;
      requireThat(account?.user.id === owner, "unauthenticated");
      const p = store.lists.get(listId)?.projection; requireThat(p, "not_found");
      const payloads = addAgain(p, items, Date.now(), true).map(payload => ({ ...payload,
        packCategory: items.find(item => itemKey(item, p.aliases) === payload.key)?.category ?? null }));
      if (!payloads.length) return true;
      const reply = report(await lists.send(listId, payloads.map(payload => intent(listId, "pack", payload))));
      if (problem(reply)) return false;
      return true;
    } });
}
function favoritesDialog(listId) {
  const status = el("p", { role: "status", class: "helper" });
  const matches = el("div");
  const input = el("input", { type: "search", class: "field", "aria-label": t("hiddenItems"), oninput: filter });
  const hidden = el("details", { ontoggle: filter }, el("summary", {}, t("hiddenItems")), input, matches,
    button(t("reviewResetMuted"), () => messageDialog("reviewResetMuted", "resetMutedHelp", () => {
      choices(listId).write(value => ({ ...value, muted: [] })); favoritesDialog(listId);
    }, {}, () => favoritesDialog(listId))));
  let suggestions = new Map(), aliases = {};
  function filter() {
    if (!hidden.open) { matches.replaceChildren(); return; }
    const query = normalize(input.value);
    matches.replaceChildren(...[...suggestions].filter(([, { terms }]) => terms.some(term => term.includes(query)))
      .map(([key, { name }]) => button(t("restoreNamed", { name }), () => act(() => {
        choices(listId).write(value => ({ ...value, muted: value.muted.filter(item => canonical(item, aliases) !== key) }));
        draw();
        if (hidden.isConnected) input.focus();
      }), "text-button")));
  }
  const content = el("div", {}, el("h2", {}, t("favoritesTitle")));
  function draw() {
    const saved = choices(listId).read(), list = store.lists.get(listId);
    const editing = document.activeElement === input;
    aliases = list?.projection.aliases ?? {};
    suggestions = new Map([...suggestionNames(list?.projection, saved.muted)]
      .map(([key, name]) => [key, { name, terms: [normalize(key), normalize(name)] }]));
    if (suggestions.size) for (const alias of Object.keys(aliases))
      suggestions.get(canonical(alias, aliases))?.terms.push(normalize(alias));
    const present = new Set(list ? listRows(list.projection).filter((row) => !isChecked(row)).map((row) => itemKey(row.facts, list.projection.aliases)) : []);
    replace(content, el("h2", { id: "dialog-heading" }, t("favoritesTitle")), paragraph("favoritesHelp", "helper"),
      ...(saved.favorites.length ? saved.favorites.map((item) => {
        const onList = present.has(itemKey(item, list?.projection.aliases));
        return el("div", { class: "favorite-row" }, el("span", { class: "item-name" }, favoriteText(item)),
          button(t(onList ? "alreadyOnList" : "quietAdd"), () => act(async () => { await reuseItems(listId, [item], status); if (content.isConnected && $("dialog").open) draw(); }), "secondary", { disabled: onList || !list || null, "aria-label": t("addNamed", { name: item.name }) }),
          button(t("favoriteRemove"), () => {
            act(() => { choices(listId).write((value) => ({ ...value, favorites: value.favorites.filter((entry) => entry.key !== item.key) })); draw(); });
          }, "text-button", { "aria-label": t("favoriteRemoveNamed", { name: item.name }) }));
      }) : [paragraph("favoritesEmpty", "helper")]),
      saved.muted.length ? hidden : null,
      el("div", { class: "button-row dialog-actions" }, status, button(t("close"), closeDialog)));
    filter();
    if (editing && input.isConnected) input.focus({ preventScroll: true });
  }
  openDialog(content, null, draw); draw();
}
function clearListDialog(listId) {
  const list = store.lists.get(listId);
  if (!list) return;
  const shown = listRows(list.projection);
  messageDialog("clearList", "clearListHelp", () => lists.send(listId, shown.map((row) => intent(listId, "delete", guardedRemoval(row, Date.now())))).then(report));
}
function shareTextDialog(listId) {
  const list = store.lists.get(listId);
  if (!list) return;
  const all = listRows(list.projection), filter = storeFilters.get(listId);
  const remaining = all.filter(row => !isChecked(row) && (!filter || row.facts.store === filter));
  const scope = remaining.length === all.length ? null : el("select", { class: "field", onchange: draw, "aria-label": t("shareText") },
    el("option", { value: "remaining" }, t("shareRemaining", { count: remaining.length })),
    el("option", { value: "all" }, t("shareEntire", { count: all.length })));
  const details = el("input", { type: "checkbox", onchange: draw });
  const field = el("textarea", { class: "field", rows: 10, readonly: true, "aria-label": t("shareText") });
  const status = el("p", { role: "status", class: "helper" });
  function draw() {
    const rows = scope?.value === "all" ? all : remaining;
    field.value = ["# " + listName(list).replace(/[\r\n\u2028\u2029]+/g, " "),
      ...rows.map(row => sharedLine(row.facts, details.checked, locale, t))].join("\n");
    status.textContent = "";
  }
  draw();
  const copy = async () => {
    try { await navigator.clipboard.writeText(field.value); status.textContent = t("textCopied"); }
    catch { field.focus(); field.select(); status.textContent = t("copyManually"); }
  };
  openDialog(el("div", {}, el("h2", {}, t("shareText")), scope, el("label", { class: "check-row" }, details, t("shareIncludeDetails")), field, status,
    el("div", { class: "button-row" }, button(t("close"), closeDialog), button(t("copyText"), copy),
      ...(navigator.share ? [button(t("share"), async () => { try { await navigator.share({ title: listName(list), text: field.value }); } catch (error) { if (error?.name === "AbortError") return; status.textContent = t("copyManually"); field.focus(); field.select(); } })] : []),
      button(t("selectText"), () => { field.focus(); field.select(); }))));
}
function transferDialog(listId, row) {
  const original = store.lists.get(listId).projection;
  const sourceKey = preferenceKey(original, itemKey(row.facts, original.aliases));
  const sourcePreference = original.preferences?.[sourceKey];
  const others = [...store.lists.values()].filter((list) => list.id !== listId && !list.archived);
  const destination = el("select", { id: "transfer-list", class: "field" },
    others.map((list) => el("option", { value: list.id }, listName(list))));
  const move = el("input", { id: "transfer-move", type: "checkbox" });
  openDialog(el("form", { onsubmit: (event) => {
    event.preventDefault();
    const target = store.lists.get(destination.value), moving = move.checked;
    if (!target || target.archived) return;
    closeDialog();
    act(async () => {
      const [payload] = addAgain(target.projection, [{ ...row.facts, key: normalize(row.facts.name) }], Date.now());
      if (!payload) { notice("transferAlready", true); return; }
      const reply = await change(target.id, "reuse", payload);
      if (problem(reply)) return;
      if (reply.results[0]?.outcome !== "applied") { notice("transferAlready", true); return; }
      const copy = reply.list.projection.rows[payload.proposedId];
      const destinationIntact = () => {
        const latest = store.lists.get(target.id);
        return copy && latest && !latest.archived && unchangedRow(latest.projection, copy) &&
          itemKey(copy.facts, latest.projection.aliases) === payload.key;
      };
      if (!destinationIntact()) { notice("transferKept", true); return; }
      const targetKey = preferenceKey(target.projection, payload.key);
      const targetPreference = target.projection.preferences?.[targetKey];
      if (sourcePreference?.category && !targetPreference?.category) {
        const saved = await change(target.id, "preference", { key: targetKey,
          expected: targetPreference?.revision ?? null, changes: { category: sourcePreference.category } });
        if (problem(saved)) return;
      }
      if (moving) {
        const source = store.lists.get(listId);
        if (!destinationIntact() || source?.projection.preferences?.[sourceKey]?.revision !== sourcePreference?.revision) {
          notice("transferKept", true); return;
        }
        const current = source && unchangedRow(source.projection, row);
        if (!current) { notice("transferKept", true); return; }
        const removal = await change(listId, "delete", guardedRemoval(current, Date.now()));
        if (problem(removal)) return;
      }
      notice("transferDone");
    });
  } }, el("h2", {}, t("transferTitle")),
  others.length ? el("div", {}, el("label", { class: "label", for: destination.id }, t("transferDestination")), destination,
    el("label", { class: "check-row", for: move.id }, move, t("transferMove"))) : paragraph("transferNoLists", "helper"),
  el("div", { class: "button-row" }, button(t("cancel"), closeDialog),
    el("button", { type: "submit", class: "primary", disabled: !others.length || null }, t("confirm")))));
}
/** The app's compact quantity: "×2" for pieces, an abbreviated unit otherwise. */
function quantityText({ quantity, unit }) {
  const amount = new Intl.NumberFormat(locale, { maximumFractionDigits: 10 }).format(Number(quantity));
  return unit === "PIECE" ? t("quantityPieces", { amount }) : unit === "PACK" ? t("quantityPacks", { amount })
    : t("quantityLabel", { amount, unit: t(unit) });
}
/** Like the app, a row starts with a capital; the stored name keeps the person's own casing. */
const displayName = (name) => name.replace(/^\p{Ll}/u, (first) => first.toUpperCase());
function queueCheck(listId, row, checked) {
  const own = generation, payload = check(row, checked, Date.now());
  checks.enqueue(listId, row.id, async () => {
    if (own !== generation || !store?.lists.has(listId)) return false;
    try {
      const result = await lists.apply(listId, "check", payload);
      return !problem(result) && result.list.projection.rows[row.id]?.facts.checked === checked;
    } catch (error) {
      if (own === generation && (selected === listId || error?.code === "unauthenticated")) failure(error);
      return false;
    }
  }, () => {
    if (own !== generation) return;
    if (screen === "lists" && selected === listId) renderLists();
    dialogRefresh?.();
    // The row is drawn again, and in shopping mode it is one labelled button, so its own text is never announced.
    if (checks.failed(listId, row.id)) $("announcement").textContent = t("checkFailedNamed", { name: row.facts.name });
    else if (checks.pending(listId, row.id)) $("announcement").textContent = "";
  });
}
function itemNode(listId, row) {
  const checked = isChecked(row), pending = checks.pending(listId, row.id);
  const metadata = [row.facts.store, row.facts.note].filter(Boolean);
  const amount = row.facts.quantity == null ? "" : quantityText(row.facts);
  const label = t(checked ? "uncheckItem" : "checkItem", { name: row.facts.name });
  const description = "details-" + row.id, failed = checks.failed(listId, row.id) && "failed-" + row.id;
  const info = el("span", { class: "item-info" },
    el("span", { class: "item-name" }, displayName(row.facts.name)),
    metadata.length ? el("span", { class: "item-meta", id: description }, metadata.join(" · ")) : null,
    failed ? el("span", { class: "dialog-error", id: failed }, t("checkFailed")) : null);
  const badge = amount ? el("span", { class: "quantity-badge", id: "amount-" + row.id }, amount) : null;
  const shopping = shoppingModes.has(listId);
  const toggle = el("button", { type: "button", class: shopping ? "check row-check" : "check", role: "checkbox",
    id: "check-" + row.id, "aria-checked": checked, "aria-label": label,
    "aria-describedby": [failed, badge?.id, metadata.length && description].filter(Boolean).join(" ") || null,
    disabled: pending || null, "aria-busy": pending, onclick: () => queueCheck(listId, row, !checked) },
    el("span", { class: "check-ring", "aria-hidden": "true" }, pending ? "…" : checked ? icon("check", 18) : null),
    shopping ? [info, badge].filter(Boolean) : []);
  return el("li", { class: "item" + (checked ? " checked" : "") }, toggle,
    shopping ? null : info, shopping ? null : badge,
    button(icon("more"), () => editDialog(listId, row), "item-edit", { id: "item-edit-" + row.id, "aria-label": t("editItem", { name: row.facts.name }) }));
}
function editDialog(listId, row) {
  const fields = {};
  const field = (key, type = "text", max = 1000) => {
    const node = el(key === "note" ? "textarea" : "input", { id: `edit-${key}`, class: "field", type: key === "note" ? null : type, maxlength: max, value: row.facts[key] ?? "",
      ...(type === "number" ? { min: 0, step: "any" } : {}) });
    fields[key] = node;
    return [el("label", { class: "label", for: `edit-${key}` }, t(key)), node];
  };
  const unit = el("select", { id: "edit-unit", class: "field" },
    units.map((k) =>
      el("option", { value: k, ...(row.facts.unit === k ? { selected: true } : {}) }, t(k))));
  const projection = store.lists.get(listId)?.projection;
  const originalKey = itemKey(row.facts, projection?.aliases);
  const savedRevisions = new Map();
  const prefKey = preferenceKey(projection, originalKey), preference = projection?.preferences?.[prefKey];
  const repeat = el("input", { id: "edit-repeat", class: "field", type: "number", min: 1, step: 1, value: preference?.repeatEveryDays ?? "" });
  const savedCategory = categories.includes(preference?.category) ? preference.category : "";
  const category = el("select", { id: "edit-category", class: "field" },
    el("option", { value: "" }, t("categoryAutomatic")),
    categories.map((k) => el("option", { value: k, ...(savedCategory === k ? { selected: true } : {}) }, t(`category${k}`))));
  const error = el("p", { class: "dialog-error", role: "alert" });
  const savedAction = (action) => () => {
    const unsaved = ["name", "note", "store", "quantity"].some((key) => fields[key].value.trim() !== String(row.facts[key] ?? "")) ||
      row.facts.quantity != null && unit.value !== row.facts.unit || repeat.value !== String(preference?.repeatEveryDays ?? "") ||
      category.value !== savedCategory;
    if (unsaved) { error.textContent = t("saveFirst"); return; }
    action();
  };
  const form = el("form", { onsubmit: (event) => {
    event.preventDefault();
    const name = fields.name.value.trim(), amount = fields.quantity.value;
    try {
      requireThat(name && normalize(name) && name.length <= 1000, "invalidName");
      requireThat(amount === "" || (Number.isFinite(Number(amount)) && Number(amount) >= 0), "invalidQuantity");
      const days = repeat.value === "" ? null : Number(repeat.value);
      requireThat(days === null || Number.isInteger(days) && days > 0 && days <= 2147483647, "invalidRepeat");
      const changes = {};
      for (const k of ["name", "note", "store"]) {
        if (k === "note" && fields[k].value === (row.facts.note ?? "").replace(/\r\n?/g, "\n")) continue;
        const value = fields[k].value.trim() || null;
        if (value !== (row.facts[k] ?? null)) changes[k] = value;
      }
      const barcode = row.facts.gtin && "gtin:" + row.facts.gtin;
      if (changes.name) changes.key = canonical(name === row.facts.gtin ? barcode : normalize(name), projection.aliases);
      const quantity = amount === "" ? null : decimal(Number(amount)), selectedUnit = amount === "" ? null : unit.value;
      if (quantity !== (row.facts.quantity ?? null) || selectedUnit !== (row.facts.unit ?? null)) {
        changes.quantity = quantity;
        changes.unit = selectedUnit;
      }
      if (busy) return;
      error.textContent = "";
      let itemSaved = false;
      form.setAttribute("aria-busy", "true");
      form.querySelectorAll("input, textarea, select, button").forEach(node => { node.disabled = true; });
      act(async () => {
        try {
          if (Object.keys(changes).length) {
            const payload = edit(row, changes, Date.now());
            if (barcode && changes.name && name !== row.facts.gtin && projection.aliases[barcode] !== changes.key) {
              payload.aliasDelta = { [barcode]: changes.key };
              payload.expectedAliasRevision = projection.aliasRevision ?? null;
            }
            const reply = await change(listId, "edit", payload, error);
            if (problem(reply)) return;
            row = reply.list.projection.rows[row.id];
            itemSaved = true;
          }
          const shared = {};
          const current = store.lists.get(listId)?.projection;
          const identity = itemKey(row.facts, current?.aliases);
          const renamed = identity !== originalKey;
          const key = renamed ? preferenceKey(projection, identity) : prefKey;
          const moveRepeat = renamed && preference?.repeatEveryDays != null;
          if (moveRepeat ? days !== null : days !== (preference?.repeatEveryDays ?? null)) shared.repeatEveryDays = days;
          if (category.value !== savedCategory) shared.category = category.value || null;
          if (Object.keys(shared).length) {
            const expected = savedRevisions.get(key) ?? projection.preferences?.[key]?.revision ?? null;
            const reply = await change(listId, "preference", { key, expected, changes: shared }, error);
            if (problem(reply)) { if (itemSaved) error.textContent = t("editPartial"); return; }
            savedRevisions.set(key, reply.list.projection.preferences?.[key]?.revision);
          }
          if (moveRepeat && key !== prefKey) {
            const cleared = await change(listId, "preference", { key: prefKey, expected: preference.revision ?? null,
              changes: { repeatEveryDays: null } }, error);
            if (problem(cleared)) { error.textContent = t("editPartial"); return; }
          }
          if (form.isConnected) {
            closeDialog();
            if (shared.repeatEveryDays) notice("repeatSaved", false, {}, [t("connectionAddPhone"), () => act(connectPhoneDialog, { rerender: false })]);
          }
        } catch (issue) {
          error.textContent = t(itemSaved ? "editPartial" : dictionary[issue?.code] ? issue.code : "serverUnavailable");
        } finally {
          form.removeAttribute("aria-busy");
          form.querySelectorAll("input, textarea, select, button").forEach(node => { node.disabled = false; });
        }
      });
    } catch (e) {
      error.textContent = t(e.code ?? "invalid");
    }
  } },
  el("h2", {}, t("editItem", { name: row.facts.name })),
  ...field("name"),
  el("div", { class: "row-grid" },
    el("div", {}, ...field("quantity", "number")),
    el("div", {}, el("label", { class: "label", for: "edit-unit" }, t("unit")), unit)),
  el("details", { class: "edit-details", open: row.facts.note || row.facts.store || savedCategory ? true : null },
    el("summary", {}, t("quietItemDetails")), ...field("note", "text", 8000), ...field("store", "text", 80),
    el("label", { class: "label", for: category.id }, t("categoryLabel")), category),
  el("details", { class: "edit-details", open: preference?.repeatEveryDays ? true : null },
    el("summary", {}, t("repeatTitle")), el("label", { class: "label", for: repeat.id }, t("repeatDays")), repeat, paragraph("repeatHelp", "helper"),
    preference?.repeatEveryDays && isChecked(row) ? button(t("addNamed", { name: row.facts.name }),
      savedAction(() => { closeDialog(); act(() => reuseItems(listId, [row.facts])); }), "text-button") : null),
  el("details", { class: "edit-actions" }, el("summary", {}, t("quietItemActions")),
    button(t("favoriteSave"), savedAction(() => act(() => {
      try { saveFavorite(listId, row); }
      catch (issue) { error.textContent = t(issue.code ?? "invalid"); }
    }))),
    button(t("transferTitle"), savedAction(() => transferDialog(listId, row))),
    button(t("remove"), () => messageDialog("quietRemoveItemTitle", "quietRemoveItemHelp",
      () => change(listId, "delete", guardedRemoval(row, Date.now())), { name: row.facts.name }, () => openDialog(form)), "danger")),
  error,
  el("div", { class: "button-row" },
    button(t("cancel"), closeDialog),
    el("button", { type: "submit", class: "primary" }, t("save"))));
  openDialog(form);
}
/** Moves picked-up items into the list's history as one trip, with Undo while the notice shows. */
function finishControl(listId, menu) {
  const group = el("div", { class: "finish-actions" });
  const description = el("p", { class: "helper", id: menu ? "menu-finish-scope" : "list-finish-scope" });
  const submit = button(t("finishShopping"), () => {
    if (checks.unsettled(listId) || busy) return;
    if (menu) closeDialog();
    act(() => finishShopping(listId));
  }, "secondary", { "aria-describedby": description.id });
  const acknowledge = button(t("checksReviewed"), () => {
    checks.acknowledge(listId); renderLists(); refresh();
  }, "text-button");
  group.append(description, submit, acknowledge);
  function refresh() {
    const current = store?.lists.get(listId);
    if (!current) { group.hidden = true; return; }
    const scope = checkoutScope(current.projection, storeFilters.get(listId));
    group.hidden = !scope.total;
    submit.disabled = checks.unsettled(listId);
    acknowledge.hidden = !checks.anyFailed(listId);
    description.textContent = t("finishScope", scope) + (submit.disabled ? " " + t(acknowledge.hidden ? "pendingChecks" : "reviewChecks") : "");
  }
  refresh();
  return { group, refresh };
}
function finishFeedback(listId) {
  const saved = lastFinish;
  if (saved?.listId !== listId) return null;
  return el("div", { class: "notice", role: "status", id: "finish-undo" },
    el("strong", {}, listName(store.lists.get(listId))), " · ", t("finished", { count: saved.count }),
    saved.partial ? el("p", { class: "helper" }, t("finishPartial"), " ", saved.remaining.join(", ")) : null, paragraph("undoLifetime", "helper"),
    button(t("undo"), () => act(async () => {
      const result = await change(listId, "undo", undo(saved.intent));
      if (problem(result)) return;
      const state = result.list.projection;
      if (result.results[0]?.outcome !== "applied" || !state.cancelledCloses?.includes(saved.intent.id) || state.trips?.[saved.intent.payload.tripId]) {
        notice("undoUnavailable", true);
      }
      if (lastFinish === saved) lastFinish = null;
    }), "text-button"),
    saved.first && store.lists.get(listId).projection.trips?.[saved.first] ?
      button(t("firstShop"), () => historyDialog(listId, "", saved.first), "text-button") : null,
    button(t("close"), () => { lastFinish = null; renderLists(); }, "text-button"));
}
async function finishShopping(listId) {
  if (checks.unsettled(listId)) return;
  const list = store.lists.get(listId), payload = list && finish(list.projection, Date.now());
  if (!payload) return;
  const own = generation;
  const reply = await change(listId, "finish", payload);
  if (own !== generation || problem(reply)) return;
  const { count, partial, remaining } = completion(reply, payload);
  if (count) {
    reviewProgress = null;
    lastFinish = { listId, count, partial, remaining, intent: reply.intent, reveal: true,
      first: !Object.keys(list.projection.trips ?? {}).length ? payload.tripId : null };
  }
  else notice("finishPartial", true);
}
function nameDialog(heading, initial, save) {
  const input = el("input", { id: "list-name", class: "field", required: true, maxlength: 100, autocomplete: "off", value: initial });
  openDialog(el("form", { onsubmit: (event) => {
    event.preventDefault();
    const name = input.value.trim();
    if (!name) return;
    closeDialog();
    if (name !== initial) act(() => save(name));
  } },
  el("h2", {}, t(heading)),
  el("label", { class: "label", for: "list-name" }, t("listName")), input,
  el("div", { class: "button-row" }, button(t("cancel"), closeDialog), el("button", { type: "submit", class: "primary" }, t(heading === "newList" ? "newList" : "save")))));
  input.focus();
  input.select();
}
function newListDialog() {
  nameDialog("newList", "", async (name) => { selected = (await lists.create(name)).id; saveNavigation(); });
}
function listMenu(listId, { focusCompact = false } = {}) {
  const list = store.lists.get(listId);
  if (!list) return;
  const values = { name: listName(list) };
  const checkout = finishControl(listId, true);
  const compactIsNew = latestUpdate === compactModeUpdate && !compactMode && !whatsNewStatus.compactModeDiscovered;
  const compactToggle = button([t("compactMode"), compactIsNew ? el("span", { class: "whats-new-badge" }, t("whatsNewBadge")) : null,
    compactMode ? el("span", { "aria-hidden": "true" }, "✓") : null], () => {
    compactMode = !compactMode;
    writeCompactMode(compactMode, localStore());
    whatsNewStatus.markCompactModeDiscovered();
    document.documentElement.dataset.compactList = String(compactMode);
    closeDialog();
  }, "secondary", { "aria-pressed": compactMode });
  openDialog(el("div", {}, el("h2", {}, listName(list)),
    el("div", { class: "menu-actions" },
      shoppingModes.has(listId) ? null : button(t("reviewTitle"), () => reviewDialog(listId)),
      button(t("historyTitle"), () => historyDialog(listId)),
      button(t("favoritesTitle"), () => favoritesDialog(listId)),
      choices(listId).read().damaged ? button(t("recoverChoices"), () => messageDialog("recoverChoices", "recoverChoicesHelp", () => { choices(listId).recover(); notice("choicesRecovered"); })) : null,
      button(t("pack_title"), () => packsDialog(listId)),
      button(t(shoppingModes.has(listId) ? "shoppingStop" : "shoppingStart"), () => toggleShopping(listId)),
      checkout.group,
      compactToggle,
      button(t("share"), () => shareDialog(listId)),
      button(t("shareText"), () => shareTextDialog(listId)),
      button(t("newList"), newListDialog),
      button(t("listColorTitle"), () => listColorDialog(listId)),
      // A rename is guarded by the name this browser showed, so two people renaming at once see a conflict.
      button(t("renameList"), () => nameDialog("renameList", list.projection.name, (name) => change(listId, "list_name", rename(list.projection, name)))),
      button(t("importTitle"), () => { closeDialog(); openImport(listId); }),
      button(t("clearList"), () => clearListDialog(listId)),
      button(t("quietPreferences"), preferencesDialog),
      button(t("archiveList"), () => messageDialog("archiveListTitle", list.role === "owner" ? "archiveListOwnerText" : "archiveListText",
        () => lists.archive(listId, true), values)),
      list.role === "owner"
        ? button(t("deleteList"), () => messageDialog("deleteListTitle", "deleteListText", () => lists.delete(listId), values), "danger")
        : button(t("leaveList"), () => messageDialog("leaveListTitle", "leaveListText", () => lists.leave(listId, account.user.id), values), "danger")),
    el("div", { class: "button-row" }, button(t("close"), closeDialog))), null, checkout.refresh);
  if (focusCompact) compactToggle.focus();
}
function listColorDialog(listId) {
  const list = store.lists.get(listId);
  if (!list) return;
  const initial = listColor(list.projection);
  let chosen = initial;
  const preview = el("h3", { "data-list-color": chosen, class: "list-color-preview" }, listName(list));
  const options = ["automatic", ...listColors].map((color) => {
    const radio = el("input", { type: "radio", name: "list-color", value: color, checked: color === chosen,
      onchange: () => { chosen = color; preview.dataset.listColor = color; } });
    return el("label", { class: "list-color-option" }, radio,
      el("span", { class: "list-color-dot", "data-list-color": color, "aria-hidden": "true" }), t(`listColor_${color}`));
  });
  openDialog(el("form", { onsubmit: (event) => {
    event.preventDefault(); closeDialog();
    if (chosen !== initial) act(() => change(listId, "list_color", colorChange(list.projection, chosen)));
  } }, el("h2", {}, t("listColorTitle")), preview,
    el("fieldset", { class: "list-color-options" }, el("legend", { class: "visually-hidden" }, t("listColorTitle")), options),
    el("div", { class: "button-row" }, button(t("cancel"), closeDialog), el("button", { type: "submit", class: "primary" }, t("save")))));
}
function openImport(listId) {
  act(async () => {
    const own = generation;
    const [packs, modelConfig, instance] = await loadImportResources();
    if (own !== generation || !store?.lists.has(listId)) return;
    const projection = () => (own === generation ? store.lists.get(listId)?.projection ?? null : null);
    const sendImport = importSender({ lists, listId, projection, occasionPacks: instance.occasionPacks === true });
    importDialog({ el, button, t, quantityText, paused: () => pausedKeys(listId), openDialog, closeDialog, dialog: $("dialog"), packs, origins: modelConfig.origins,
      server: instance.ai ? { csrf: account.csrfToken } : null, projection,
      capture: sendImport,
      setTotal: async payload => !problem(await lists.apply(listId, "edit", payload)),
      valid: () => projection() !== null, finished: () => { clearNotice(); return render(); } });
  }, { rerender: false });
}
function variantDialog(listId) {
  const own = generation, entry = [...variants.values()].find(item => item.listId === listId);
  const active = () => generation === own && selected === listId && screen === "lists" &&
    store?.lists.has(listId) && !store.lists.get(listId).archived;
  if (!entry || !active()) return;
  const details = (label, facts) => el("section", { class: "capture-retry" },
    el("h3", {}, t(label)), el("strong", {}, facts.name),
    facts.quantity == null ? null : el("p", {}, t("quantity"), " · ",
      new Intl.NumberFormat(locale, { maximumFractionDigits: 15 }).format(Number(facts.quantity)), " ", t(facts.unit)),
    facts.note ? el("p", {}, t("note"), " · ", facts.note) : null,
    facts.store ? el("p", {}, t("store"), " · ", facts.store) : null,
    facts.gtin ? el("p", {}, "GTIN · ", facts.gtin) : null);
  const error = el("p", { class: "dialog-error", role: "alert" });
  const name = el("input", { class: "field", maxlength: 1000, required: true, value: entry.name,
    oninput: event => { entry.name = event.target.value; error.textContent = ""; } });
  function advance() {
    variants.delete(entry.key);
    if (!active()) return;
    if (form.isConnected) { closeDialog(); variantDialog(listId); }
    renderLists();
  }
  const keep = button(t("variantKeep"), advance);
  const save = el("button", { type: "submit", class: "primary" });
  function restore() {
    name.disabled = !!entry.pending;
    keep.textContent = t(entry.pending ? "dismissRetry" : "variantKeep");
    save.textContent = t(entry.pending ? "retryCapture" : "variantSave");
    keep.disabled = save.disabled = false;
    if (entry.pending) error.textContent = t("captureUncertain");
  }
  const form = el("form", { onsubmit: event => {
    event.preventDefault();
    if (busy || !active() || !form.isConnected) return;
    name.disabled = keep.disabled = save.disabled = true;
    act(async () => {
      try {
        await saveVariant(lists, store.lists.get(listId), entry, Date.now());
        if (own === generation) advance();
      } catch (issue) {
        if (own !== generation) return;
        if (!form.isConnected || issue.code === "unauthenticated") throw issue;
        error.textContent = t(dictionary[issue.code] ? issue.code : "serverUnavailable");
        restore();
      }
    }, { rerender: false });
  } },
    el("h2", {}, t("variantTitle")),
    details("variantExisting", entry.conflict.current), details("variantIncoming", entry.conflict.incoming),
    el("label", { class: "label variant-name" }, t("variantName"), name), error,
    el("div", { class: "button-row" }, button(t("close"), closeDialog), keep, save));
  restore();
  openDialog(form, null, () => { if (!active()) closeDialog(); });
}
function personRow(name, detail, action) {
  return el("div", { class: "account-row" },
    el("div", { class: "avatar", "aria-hidden": "true" }, (name || "?").slice(0, 1).toUpperCase()),
    el("div", { class: "account-info" }, el("div", { class: "account-name" }, name), detail ? el("div", { class: "account-detail" }, detail) : null),
    action);
}
/** People with access, and a search over this server's accounts: picking someone shares the list at once. */
function shareDialog(listId) {
  if (config.emailInvitations) return emailSharingDialog(listId);
  let found = [], searched = null, lookups = 0, timer = null;
  const heading = el("h2", {}), members = el("div", {}), results = el("div", { "aria-live": "polite" });
  const error = el("p", { class: "dialog-error", role: "alert" });
  const search = el("input", { id: "share-search", class: "field", type: "search", autocomplete: "off", maxlength: 200,
    placeholder: t("shareSearch") });
  const run = (action) => act(async () => {
    error.textContent = "";
    try { await action(); }
    catch (e) {
      if (e?.code === "unauthenticated") throw e;
      error.textContent = t(dictionary[e?.code] ? e.code : "serverUnavailable");
    }
    draw();
  });
  function draw() {
    if (!heading.isConnected) return;
    const list = store?.lists.get(listId);
    if (!list) {
      closeDialog();
      return;
    }
    heading.textContent = t("shareTitle", { name: listName(list) });
    members.replaceChildren(...access(list, account.user.id).map((m) => personRow(m.you ? t("youName", { name: m.name }) : m.name, t(m.role),
      m.action === "remove" ? button(t("shareRemove"), () => run(() => lists.removeMember(listId, m.id)), "secondary", { "aria-label": t("shareRemovePerson", { name: m.name }) })
        : m.action === "leave" ? button(t("leaveList"), () => messageDialog("leaveListTitle", "leaveListText", () => lists.leave(listId, m.id), { name: listName(list) }), "danger")
          : null)));
    const present = new Set([list.owner.id, ...list.members.map((m) => m.id)]);
    const candidates = found.filter((p) => !present.has(p.id));
    results.replaceChildren(...(searched === null ? [] : candidates.length
      ? candidates.map((p) => personRow(p.name, p.detail, button(t("shareAdd"), () => messageDialog("shareConfirmTitle", "shareConfirmHelp", () => lists.addMember(listId, p.id), { name: p.name, detail: p.detail ?? "", list: listName(list) }, () => shareDialog(listId)), "primary", { "aria-label": t("shareAddPerson", { name: p.name }) })))
      : [paragraph(searched ? "shareNoMatch" : found.length ? "shareEveryone" : "shareNoPeople", "helper")]));
  }
  async function lookup() {
    const mine = ++lookups, query = search.value.trim();
    try {
      const people = await lists.people(query);
      if (mine !== lookups) return;
      found = people;
      searched = query;
      draw();
    } catch (e) {
      if (mine === lookups) error.textContent = t(dictionary[e?.code] ? e.code : "serverUnavailable");
    }
  }
  search.addEventListener("input", () => { clearTimeout(timer); timer = setTimeout(lookup, 250); });
  openDialog(el("div", {}, heading,
    el("p", { class: "label" }, t("peopleWithAccess")), members,
    el("label", { class: "label", for: "share-search" }, t("shareAddPeople")), search, results, error,
    paragraph("shareHelp", "helper"), paragraph(config.directoryVisibility === "collaborators" ? "directoryCollaborators" : "directoryAll", "helper"),
    el("div", { class: "button-row" }, button(t("close"), closeDialog))),
  () => { clearTimeout(timer); lookups++; }, draw);
  draw();
  lookup();
  search.focus();
}
/** Pending mail is separate from membership. The list feed remains the authority for people with access. */
function emailSharingDialog(listId = null) {
  let pending = [], closed = false, loading = false;
  const heading = el("h2", {}), members = el("div", {}), rows = el("div", { "aria-live": "polite" });
  const error = el("p", { class: "dialog-error", role: "alert" });
  const email = el("input", { id: "invite-email", class: "field", type: "email", autocomplete: "email", maxlength: 254, required: true });
  const submit = el("button", { type: "submit", class: "primary" }, t("sendInvitation"));
  async function refresh() {
    if (closed || loading) return;
    loading = true;
    try {
      const next = await invitations.list(listId);
      if (JSON.stringify(next) !== JSON.stringify(pending)) { pending = next; if (!closed) draw(); }
    }
    catch (e) { if (!closed) error.textContent = t(dictionary[e?.code] ? e.code : "serverUnavailable"); }
    finally { loading = false; }
  }
  const run = (action) => act(async () => {
    error.textContent = "";
    try { await action(); await refresh(); }
    catch (e) { if (e?.code === "unauthenticated") throw e; error.textContent = t(dictionary[e?.code] ? e.code : "serverUnavailable"); }
  }, { rerender: false });
  function draw() {
    if (closed) return;
    const list = listId ? store?.lists.get(listId) : null;
    if (listId && !list) { closeDialog(); return; }
    heading.textContent = list ? t("shareTitle", { name: listName(list) }) : t("invitePeopleTitle");
    members.replaceChildren(...(list ? access(list, account.user.id).map((m) => personRow(m.you ? t("youName", { name: m.name }) : m.name, t(m.role),
      m.action === "remove" ? button(t("shareRemove"), () => run(() => lists.removeMember(listId, m.id)))
        : m.action === "leave" ? button(t("leaveList"), () => run(async () => { await lists.leave(listId, m.id); closeDialog(); render(); }), "danger") : null)) : []));
    rows.replaceChildren(...pending.filter((p) => !["accepted", "revoked"].includes(p.state)).map((p) => {
      const seconds = Math.max(0, Math.ceil((p.resendAt - Date.now()) / 1000));
      const manageable = p.senderId === account.user.id || list?.role === "owner";
      return personRow(p.email, t(p.state === "expired" ? "inviteExpired" : p.delivery === "failed" ? "inviteDeliveryFailed" : p.delivery === "sent" ? "inviteDeliverySent" : "inviteDeliveryQueued"),
        manageable ? el("div", { class: "button-row" },
          p.state === "pending" ? button(seconds ? t("inviteResendIn", { seconds }) : t("resendInvitation"), () => run(() => invitations.resend(listId, p.id)), "secondary", { disabled: seconds ? true : null, "data-resend-at": p.resendAt }) : null,
          button(t("cancelInvitation"), () => run(() => invitations.cancel(listId, p.id)), "text-button")) : null);
    }));
  }
  const form = el("form", { onsubmit: async (event) => {
    event.preventDefault(); submit.disabled = true;
    try { await run(async () => { await invitations.send(listId, email.value, locale); email.value = ""; notice("invitationSent"); }); }
    finally { submit.disabled = false; }
  } }, el("label", { class: "label", for: "invite-email" }, t("emailAddress")), email,
    el("div", { class: "button-row" }, submit));
  const timer = setInterval(() => {
    for (const node of rows.querySelectorAll("[data-resend-at]")) {
      const seconds = Math.max(0, Math.ceil((Number(node.dataset.resendAt) - Date.now()) / 1000));
      node.textContent = seconds ? t("inviteResendIn", { seconds }) : t("resendInvitation"); node.disabled = seconds > 0;
    }
  }, 1000), poll = setInterval(refresh, 5000);
  openDialog(el("div", {}, heading, listId ? el("p", { class: "label" }, t("peopleWithAccess")) : null, members,
    paragraph(listId ? "inviteHelp" : "inviteBetaHelp", "helper"), form, rows, error,
    el("div", { class: "button-row" }, button(t("close"), closeDialog))),
  () => { closed = true; clearInterval(timer); clearInterval(poll); }, draw);
  draw(); refresh(); email.focus();
}
const date = (n) => Number.isFinite(n)
  ? new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short" }).format(n)
  : t("dateUnknown");
const accountLabel = (user) => accountName(user) || t("account");
function clearConnectionRequest() {
  pendingConnectionId = null;
  try { sessionStorage.removeItem("usuals-connect-request"); } catch {}
  history.replaceState(null, "", "/");
}
/** A phone that signed in through this browser: approve it after checking it shows the same code. */
async function renderConnectionApproval(own, id) {
  let ticket;
  try { ticket = await api("/api/connect/" + id); }
  catch (error) {
    if (own === generation && ["not_found", "invalid"].includes(error.code)) {
      clearConnectionRequest(); notice("connectExpired", true); await render(); return;
    }
    throw error;
  }
  if (own !== generation) return;
  const compare = el("input", { type: "checkbox", required: true });
  $("content").replaceChildren(title("connectionTitle", "connectionCompare"),
    el("form", { class: "paper panel-body", onsubmit: event => { event.preventDefault(); act(async () => {
      requireThat(compare.checked);
      try { await api("/api/connect/" + id + "/approve", { method: "POST", csrf: account.csrfToken }); }
      catch (error) {
        if (error.code !== "not_found") throw error;
        clearConnectionRequest(); notice("connectExpired", true); return;
      }
      clearConnectionRequest(); connectionDone = true;
    }); } }, el("p", { class: "server-address" }, location.origin),
      el("p", { class: "pair-code", "aria-label": t("connectionCodeLabel") }, spaced(connectionCode(ticket.fingerprint))),
      el("label", { class: "check-row" }, compare, t("connectionCompared")),
      el("button", { type: "submit", class: "primary" }, t("approvePhone")),
      button(t("cancel"), () => { clearConnectionRequest(); render().catch(failure); })));
}
function qrCode(uri) {
  const matrix = qrMatrix(uri), size = matrix.length + 8, ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", `0 0 ${size} ${size}`); svg.setAttribute("class", "pair-qr");
  svg.setAttribute("role", "img"); svg.setAttribute("aria-label", t("connectQr"));
  const background = document.createElementNS(ns, "rect");
  background.setAttribute("width", String(size)); background.setAttribute("height", String(size)); background.setAttribute("fill", "#fff");
  const path = document.createElementNS(ns, "path");
  path.setAttribute("fill", "#000");
  path.setAttribute("d", matrix.flatMap((row, y) => row.flatMap((dark, x) => dark ? [`M${x + 4},${y + 4}h1v1h-1z`] : [])).join(""));
  svg.append(background, path); return svg;
}
/** One QR for the person's own phone. The phone that scans it connects to this account at once, with no code to compare. */
async function connectPhoneDialog() {
  const own = generation, secret = crypto.getRandomValues(new Uint8Array(32));
  const offer = await api("/api/connect/offers", { method: "POST", csrf: account.csrfToken, body: { secretHash: await hash(secret) } });
  if (own !== generation) return;
  const qr = qrCode(connectLink(location.origin, offer.id, secret));
  secret.fill(0);
  const status = el("p", { class: "helper", role: "status" }, t("connectPhoneWaiting"));
  const again = button(t("connectNewCode"), () => { closeDialog(); act(connectPhoneDialog, { rerender: false }); });
  again.hidden = true;
  let closed = false, polling = false;
  const stop = () => { closed = true; clearInterval(poller); qr.remove(); };
  const end = (key, retry = false) => { stop(); status.textContent = t(key); again.hidden = !retry; };
  const poll = async () => {
    if (closed || polling) return;
    polling = true;
    try {
      const found = await api("/api/connect/offers/" + offer.id).catch(e => { if (e.code === "not_found") return null; throw e; });
      if (closed) return;
      if (found?.ticket) end("connectionApproved");
      // Only the server knows when the code ends: this device's clock may be wrong.
      else if (!found) end("connectExpired", true);
    } catch { if (!closed) status.textContent = t("connectTrouble"); } finally { polling = false; }
  };
  const poller = setInterval(poll, 2000);
  const heading = el("h2", { tabindex: -1 }, t("connectionAddPhone"));
  openDialog(el("div", { class: "pair-device" }, heading, paragraph("connectPhoneIntro"),
    el("p", { class: "server-address" }, location.origin),
    el("div", { class: "pair-layout" }, qr,
      el("div", { class: "pair-instructions" },
        el("ol", { class: "setup-steps" }, el("li", {}, t("connectPhoneStepScan")), el("li", {}, t("connectPhoneStepOpen"))),
        status)),
    el("div", { class: "button-row" }, again, button(t("close"), closeDialog))), () => {
    stop();
    if (screen === "account") render().catch(failure);
  });
  heading.focus();
}
/** The /connect page a phone camera opens: it hands the code to the installed app. */
function connectLanding() {
  return el("section", { class: "paper panel-body" }, el("h2", {}, t("connectLandingTitle")), paragraph("connectLandingText"),
    el("p", { class: "server-address" }, location.origin),
    el("div", { class: "button-row" }, el("a", { class: "primary", href: connectAppLink(pendingConnect) }, t("openInUsuals")),
      button(t("close"), () => { pendingConnect = null; render().catch(failure); })));
}
async function serverSettingsDialog() {
  const own = generation, settings = await api("/v1/ai/settings", { csrf: account.csrfToken });
  if (own !== generation) return;
  const key = el("input", { type: "password", class: "field", autocomplete: "off", maxlength: 4096, "aria-label": t("importModelKey") });
  const selected = settings.profiles.find(p => p.id === settings.selected);
  const advanced = el("details", {}, el("summary", {}, t("settingsAdvanced")),
    selected ? el("p", { class: "helper" }, selected.model + " · " + selected.imageModel + " · " + selected.baseUrl) : null,
    el("p", { class: "helper" }, t("serverAiUsage", { used: settings.used, limit: settings.dailyLimit })),
    button(t("serverAiDefault"), () => act(async () => { await api("/v1/ai/settings", { method: "POST", csrf: account.csrfToken, body: {} }); closeDialog(); })),
    el("label", { class: "label" }, t("serverAiPersonal"), key), paragraph("serverAiKeyHelp", "helper"),
    ...settings.profiles.map(p => button(p.label + " · " + p.model, () => act(async () => {
      await api("/v1/ai/settings", { method: "POST", csrf: account.csrfToken, body: { profile: p.id, ...(key.value ? { key: key.value } : {}) } }); closeDialog();
    }))));
  openDialog(el("div", {}, el("h2", {}, t("serverAiTitle")),
    selected ? el("section", {}, paragraph("serverAiConfigured"), el("p", {}, selected.label),
      el("p", { class: "helper" }, t(selected.isLocal ? "serverAiLocal" : "serverAiExternal"))) : paragraph("ai_unavailable"),
    paragraph("serverAiPrivacy"), advanced,
    el("div", { class: "button-row" }, button(t("close"), closeDialog))), () => { key.value = ""; });
}
async function renderAccount(own) {
  const user = account.user;
  const label = accountLabel(user), detail = accountLogin(user);
  const identity = el("section", { class: "account-identity" },
    el("p", { class: "eyebrow" }, t("signedInAs")),
    el("p", { class: "account-name" }, label),
    detail && detail !== label ? el("p", { class: "account-detail" }, detail) : null,
    el("p", { class: "account-detail" }, location.host),
    user.admin ? el("span", { class: "badge" }, t("administrator")) : null);
  const load = (path, field) => api(path).then((value) => value[field]).catch((e) => {
    if (own === generation) failure(e);
    return [];
  });
  const [phones, sessions] = await Promise.all([load("/api/connections", "connections"), load("/api/sessions", "sessions")]);
  // The person may have moved to another view while these loaded.
  if (own !== generation || !account || view !== "account") return;
  const phonesCard = el("section", { class: "paper" }, el("div", { class: "panel-body" },
    el("h2", {}, t("connectionAddPhone")),
    paragraph("phonesHelp", "helper"),
    el("div", { class: "button-row account-primary" }, button(t("connectionAddPhone"), () => act(connectPhoneDialog, { rerender: false }), "primary")),
    el("details", { class: "account-disclosure" }, el("summary", {}, t("connectionSessions"), el("span", { class: "count" }, phones.length)),
      ...phones.map((phone) => personRow(t("phoneLabel", { id: phone.id.slice(-4) }), t("phoneExpiry", { date: date(phone.expiresAt) }),
        button(t("connectionRevoke"), () => messageDialog("disconnectTitle", "disconnectText", async () => {
          await api(`/api/connections/${phone.id}/revoke`, { method: "POST", csrf: account.csrfToken, status: [200, 204] });
        })))),
      phones.length ? null : paragraph("noPhones", "helper"))));
  const sessionRows = sessions.map((session) => el("div", { class: "account-row" },
    el("div", { class: "account-info" },
      el("div", { class: "account-name" }, session.current ? t("currentSession") : t("sessionCreated", { date: date(session.createdAt) })),
      el("div", { class: "account-detail" }, t("sessionExpiry", { date: date(session.expiresAt) }))),
    button(t("revoke"), () => messageDialog("confirmRevoke", "confirmRevokeText", async () => {
      await api(`/api/sessions/${session.id}/revoke`, { method: "POST", csrf: account.csrfToken, status: 204 });
      if (session.current) await leaveAccount();
    }))));
  const settings = el("section", { class: "paper account-settings" },
    el("details", { class: "account-disclosure" }, el("summary", {}, t("serverAiTitle")),
      paragraph("serverAiPrivacy", "helper"),
      button(t("quietAiSettings"), () => act(serverSettingsDialog, { rerender: false }))),
    el("details", { class: "account-disclosure" }, el("summary", {}, t("quietSecurity")),
      el("div", { class: "button-row" },
        ...(user.issuer === "urn:usuals:local" ? [button(t("changePassword"), passwordDialog)] : []),
        button(t("signOut"), () => act(async () => {
          await api("/auth/logout", { method: "POST", csrf: account.csrfToken, status: 204 });
          await leaveAccount();
        })))),
    el("details", { class: "account-disclosure" }, el("summary", {}, t("sessions"), el("span", { class: "count" }, sessions.length)),
      ...sessionRows, paragraph("sessionHelp", "helper")));
  screen = "account";
  $("content").replaceChildren(el("section", { class: "hero" }, el("h1", {}, t("quietAccountTitle"))),
    el("div", { class: "panel" }, identity, phonesCard, settings));
}
async function renderAdmin(own, after = null, previous = []) {
  if (!account?.user.admin) {
    view = "account";
    await render();
    return;
  }
  let result;
  try {
    result = await api("/api/admin/users" + (after ? "?after=" + encodeURIComponent(after) : ""));
  } catch (e) {
    if (own === generation) failure(e);
    return;
  }
  if (own !== generation || view !== "admin") return;
  const people = [...previous, ...result.users];
  const rows = people.map((u) => el("div", { class: "account-row" },
    el("div", { class: "avatar", "aria-hidden": "true" }, accountLabel(u).slice(0, 1).toUpperCase()),
    el("div", { class: "account-info" },
      el("div", { class: "account-name" }, accountLabel(u)),
      el("div", { class: "account-detail" }, u.username || u.email || u.subject)),
    u.disabled ? el("span", { class: "badge" }, t("disabled")) : u.admin ? el("span", { class: "badge" }, t("administrator")) : null,
    button(t(u.disabled ? "enable" : "disable"), () => u.disabled
      ? act(async () => {
        await api(`/api/admin/users/${u.id}`, { method: "POST", body: { disabled: false }, csrf: account.csrfToken });
      })
      : messageDialog("confirmDisable", "confirmDisableText", async () => {
        await api(`/api/admin/users/${u.id}`, { method: "POST", body: { disabled: true }, csrf: account.csrfToken });
        if (u.id === account.user.id) await leaveAccount();
      })),
    ...(u.issuer === "urn:usuals:local" && u.id !== account.user.id
      ? [button(t("resetPassword"), () => messageDialog("resetPasswordTitle", "resetPasswordText", async () => {
        const own = generation;
        const reset = await api(`/api/admin/users/${u.id}/reset-local-password`, { method: "POST", csrf: account.csrfToken });
        if (own !== generation) return;
        await render();
        if (own === generation) secretDialog(reset);
      }))]
      : []),
    button(t("revokeAll"), () => messageDialog("confirmRevoke", "confirmRevokeText", async () => {
      await api(`/api/admin/users/${u.id}/revoke-sessions`, { method: "POST", csrf: account.csrfToken, status: 204 });
      if (u.id === account.user.id) await leaveAccount();
    }))));
  $("content").replaceChildren(
    title("adminTitle", "adminSubtitle"),
    el("div", { class: "panel" },
      paragraph("adminHelp", "warning-box"),
      ...(config?.emailInvitations ? [el("div", { class: "button-row" }, button(t("invitePeopleTitle"), () => emailSharingDialog(), "primary"))] : []),
      ...(config?.localEnabled ? [el("div", { class: "button-row" }, button(t("createLocalUser"), localUserDialog, "primary"))] : []),
      el("section", { class: "paper" }, el("div", { class: "panel-body" },
        ...rows,
        ...(!rows.length ? [paragraph("noPeople")] : []),
        ...(result.next ? [el("div", { class: "button-row" },
          button(t("morePeople"), () => act(() => renderAdmin(own, result.next, people), { rerender: false })))] : [])))));
}
function saveNavigation(replace = false) {
  const url = new URL(location.href); url.searchParams.set("view", view);
  if (selected) url.searchParams.set("list", selected); else url.searchParams.delete("list");
  history[replace ? "replaceState" : "pushState"](null, "", url);
}
function readNavigation() {
  const params = new URL(location.href).searchParams;
  view = ["account", "admin"].includes(params.get("view")) ? params.get("view") : "list";
  selected = params.get("list");
}
readNavigation();
window.addEventListener("popstate", () => { readNavigation(); closeDialog(false); render().catch(failure); });
$("navigation").addEventListener("click", (event) => {
  const node = event.target.closest("[data-view]");
  if (node) {
    view = node.dataset.view;
    saveNavigation();
    clearNotice();
    render().catch(failure);
  }
});
document.addEventListener("visibilitychange", () => { clearActivity(); feed?.nudge(); });
window.addEventListener("storage", (event) => { if (event.key === null || event.key === notificationChoices?.key) clearActivity(); });
window.addEventListener("online", () => feed?.nudge());
$("dialog").addEventListener("cancel", (event) => {
  event.preventDefault();
  if (tutorialActive) finishTutorial();
  else dialogCancellation.invoke(closeDialog);
});
// Chrome closes a dialog on the next Escape after a refused one, without asking again.
document.addEventListener("keydown", (event) => {
  if (event.key !== "Escape" || event.isComposing || !$("dialog").open || !dialogCancellation.handler) return;
  event.preventDefault();
  dialogCancellation.invoke(closeDialog);
});
$("preferences").addEventListener("click", preferencesDialog);
async function bootstrap() {
  let inventory = await fetch("/api/locale-inventory", { credentials: "same-origin", cache: "no-store", redirect: "error" });
  if (inventory.status === 404) inventory = await fetch("/locales.json", { credentials: "same-origin", cache: "no-store", redirect: "error" });
  requireThat(inventory.ok);
  const inventoryRows = await inventory.json();
  availableLocales = inventoryRows.map(row => typeof row === "string" ? row : row.code);
  localeNames = Object.fromEntries(inventoryRows.filter(row => typeof row === "object").map(row => [row.code, row.nativeName]));
  requireThat(Array.isArray(availableLocales) && availableLocales.includes("en") &&
    availableLocales.every((code) => /^[a-z]{2}(?:-[A-Za-z0-9]{2,8})?$/.test(code)));
  let preferred = "en";
  try {
    const saved = localStorage.getItem("usuals-language");
    if (availableLocales.includes(saved)) preferred = saved;
  } catch {}
  await localeLoad(preferred);
  loadImportResources().catch(() => {});
  if (location.hash) history.replaceState(null, "", location.pathname + location.search);
  $("content").replaceChildren(loadingAppearance());
  await loadAccount();
  if (signInFailure) { notice(signInFailure, true); signInFailure = null; }
  else if (!tutorialSeen && !pendingConnect && !config?.emailInvitations) tutorialDialog();
}
function startupFailure() {
  $("content").replaceChildren(el("section", { role: "alert" }, el("h1", {}, "Usuals"),
    el("p", {}, "Unable to start. Check your connection and try again."),
    button("Retry", () => { $("content").replaceChildren(); bootstrap().catch(startupFailure); })));
}
const { localAuthDialog, passwordDialog, localUserDialog, secretDialog } = accountDialogs({
  el, button, t, paragraph, api, openDialog, closeDialog, getGeneration: () => generation,
  getAccount: () => account, getDictionary: () => dictionary, loadAccount, leaveAccount, render,
  clearNotice, notice, requireThat, date: value => date(value),
});
bootstrap().catch(startupFailure);

function welcomeActions() {
  if (!config?.enabled) return [paragraph("ssoDisabled", "warning-box")];
  const actions = [];
  if (config.registrationPath && !config.invitationOnly)
    actions.push(el("a", { class: "primary", href: config.registrationPath }, t("createAccount")));
  if (config.localEnabled)
    actions.push(button(t("localSignIn"), () => localAuthDialog(false), "primary"));
  if (config.oidcEnabled)
    actions.push(el("a", { class: config.localEnabled || config.registrationPath ? "secondary" : "primary", href: "/auth/login" }, t(config.emailInvitations ? "emailSignIn" : "signIn")));
  if (config.localEnabled)
    actions.push(el("details", { class: "auth-help" }, el("summary", {}, t("quietAccountHelp")),
      button(t("activateAccount"), () => localAuthDialog(true), "text-button")));
  return actions;
}
