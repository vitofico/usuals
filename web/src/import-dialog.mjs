import { rowRevisions } from "./shopping.mjs";
import { units } from "./units.mjs";
import { Problem, requireThat } from "./wire.mjs";
import { canonical, decimal, edit, isChecked, rows as listRows } from "./intents.mjs";
import { normalize } from "./identity.mjs";
import { markdownDocument, ingredient, combineIngredient, shortfall } from "./import.mjs";
import { ServerModel } from "./server-model.mjs";
import { ImageModel } from "./image-model.mjs";
import { keepFocus } from "./dialog-focus.mjs";
import { preparePhoto, photoBlob, visionChallenge, PhotoCamera } from "./photo.mjs";

/** `projection` reads the destination list as the server last sent it; `capture` sends the confirmed items to it. */
export function importDialog({ el, button, t, paused = () => [], quantityText = row => t("quantityLabel", { amount: row.quantity, unit: t(row.unit) }), openDialog, closeDialog, dialog, packs, origins, server = null, projection, capture: send, setTotal, valid, finished, signedOut = () => {} }) {
  let closed = false, busy = false, committing = false, mode = "markdown", rows = [], selected = new Set(), image = null, blobUrl = null, camera = null, cameraReady = false;
  let localReview = false;
  const model = server ? new ServerModel({ csrf: server.csrf, valid }) : new ImageModel({ origins, challenge: visionChallenge });
  const error = el("p", { class: "dialog-error", role: "alert" }), status = el("p", { class: "helper", role: "status" });
  // What a running request does. It stays outside the panes, whose aria-busy would keep it from being announced.
  const working = el("p", { class: "helper", role: "status" });
  const root = el("div", { class: "import-dialog" });
  const markdown = el("textarea", { id: "import-markdown", class: "field", rows: 5, maxlength: 30001, spellcheck: false });
  const markdownFile = el("input", { id: "import-markdown-file", type: "file", accept: ".md,.markdown,.txt,text/markdown,text/plain" });
  const photoFile = el("input", { id: "import-photo-file", type: "file", accept: "image/jpeg,image/png" });
  const preview = el("img", { class: "import-preview", alt: t("importPhotoPreview"), hidden: true });
  const video = el("video", { class: "import-preview", autoplay: true, muted: true, playsinline: true, hidden: true });
  const endpoint = el("input", { id: "import-endpoint", class: "field", type: "url", required: true, autocomplete: "off" });
  const modelName = el("input", { id: "import-model", class: "field", required: true, maxlength: 128, autocomplete: "off" });
  const key = el("input", { id: "import-key", class: "field", type: "password", autocomplete: "off", maxlength: 4096 });
  const httpConsent = el("input", { type: "checkbox" });
  const consentLabel = el("label", { class: "check-row", hidden: true }, httpConsent, t("importModelHttpConsent"));
  endpoint.addEventListener("input", () => {
    httpConsent.checked = false;
    consentLabel.hidden = !/^http:/i.test(endpoint.value.trim());
  });
  const limit = el("input", { id: "import-limit", class: "field", type: "number", min: 2, max: 200, value: 20, required: true });
  const cancel = button(t("cancel"), closeDialog);
  const review = el("section", { hidden: true }), reviewList = el("ul", { class: "import-review" });
  const reviewHeading = el("h3", { tabindex: -1 }, t("importReviewTitle"));
  const reviewHelp = el("p", { class: "helper" }), importProgress = el("p", { class: "helper", role: "status" });
  const reviewPhoto = el("a", { target: "_blank", rel: "noopener", class: "review-original", hidden: true },
    el("span", {}, t("receipt_compare")));
  const textPane = el("section", { hidden: true }), recipeText = el("textarea", { class: "field", rows: 8, "aria-label": t("importRecipeText") });
  const markdownPane = el("section"), photoPane = el("section", { hidden: true });
  const controls = el("div", { class: "source-choices", role: "group", "aria-label": t("importSource") });
  const sources = server ? ["markdown", "photo", "text"] : ["markdown", "photo"];
  const sourceButtons = sources.map(source => button(t(source === "markdown" ? "importMarkdown" : source === "photo" ? "importPhoto" : "importRecipeText"), () => {
    stopCamera(); mode = source; update();
  }));
  controls.append(...sourceButtons);
  const current = () => !closed && valid();
  function fail(problem) {
    const code = problem?.code;
    if (code === "unauthenticated") { signedOut(); return; }
    // The shared too_large text is about the list, so it only fits once the reviewed items are being added.
    const shown = code === "too_large" && review.hidden ? "importTooLarge" : code;
    error.textContent = t(/^(import|ai_)/.test(shown) || ["too_large", "rate_limited", "unavailable"].includes(shown) ? shown : "importFailed");
  }
  function stopCamera() { camera?.stop(); camera = null; cameraReady = false; video.hidden = true; capture.hidden = true; }
  function showPhoto(value) {
    if (blobUrl) URL.revokeObjectURL(blobUrl);
    image = value; blobUrl = URL.createObjectURL(photoBlob(value)); preview.src = blobUrl; preview.hidden = false;
  }
  async function run(action) {
    if (busy || !current()) return;
    const restoreFocus = keepFocus(root);
    busy = true; error.textContent = ""; update();
    try { await action(); } catch (problem) { if (current()) fail(problem); }
    finally { busy = false; working.textContent = ""; if (current()) { update(); restoreFocus(); } }
  }
  function update() {
    const reviewing = rows.length > 0 || !review.hidden;
    reviewHelp.textContent = t(mode === "markdown" || (reviewing && localReview) ? "importMarkdownReviewHelp" : "importReviewHelp");
    if (reviewing && mode === "photo" && blobUrl) {
      reviewPhoto.hidden = false; reviewPhoto.href = blobUrl;
      if (preview.parentNode !== reviewPhoto) reviewPhoto.prepend(preview);
    } else {
      reviewPhoto.hidden = true;
      if (preview.parentNode !== photoPane) photoPane.append(preview);
    }
    controls.hidden = reviewing; markdownPane.hidden = reviewing || mode !== "markdown"; photoPane.hidden = reviewing || mode !== "photo";
    textPane.hidden = reviewing || mode !== "text";
    sourceButtons.forEach((node, i) => { node.className = `source-choice${sources[i] === mode ? " active" : ""}`; node.setAttribute("aria-pressed", String(sources[i] === mode)); });
    root.querySelectorAll("input, textarea, select, button").forEach(node => { node.disabled = busy; });
    cancel.disabled = committing;
    for (const pane of [photoPane, textPane]) pane.setAttribute("aria-busy", String(busy));
    photoFile.disabled = busy || (!server && !model.status.verified);
    startCamera.disabled = busy || (!server && !model.status.verified) || !!camera;
    capture.disabled = busy || !cameraReady;
    readPhoto.disabled = busy || !image || (server ? !model.status.configured : !model.status.verified);
    if (readText) {
      const oversized = recipeText.value.length > 30000;
      excerptLimit.hidden = !oversized;
      localText.disabled = busy || oversized || !recipeText.value.trim();
      readText.disabled = localText.disabled || !model.status.configured;
    }
    back.hidden = !reviewing; add.hidden = !reviewing;
    add.disabled = busy || !selected.size;
    add.textContent = t("importAdd", { count: selected.size });
    reviewList.querySelectorAll("input[data-existing]").forEach(node => { node.disabled = true; });
    rows.filter(row => row.completed).forEach(row => row.controls?.forEach(node => { node.disabled = true; }));
    reviewList.querySelectorAll("input[type=checkbox]").forEach((node, index) => { if (rows[index]?.completed) { node.disabled = true; node.checked = false; } });
    importProgress.textContent = rows.some(row => row.completed) ? t("importProgress", { count: rows.filter(row => row.completed).length }) : "";
    if (server || !model.status.configured) status.textContent = "";
    else status.textContent = t(model.status.verified ? "importModelReady" : "importModelNotReady", { used: model.status.used, limit: model.status.limit });
  }
  function indexedRows(p) {
    const matches = new Map();
    if (p) for (const row of listRows(p)) {
      const key = canonical(row.facts.key, p.aliases);
      // An ambiguous key is present but cannot be the target of an edit.
      matches.set(key, matches.has(key) ? null : row);
    }
    return matches;
  }
  function refreshRows({ only, p = projection(), matches = indexedRows(p) } = {}) {
    const preceding = new Set();
    for (const [index, row] of rows.entries()) {
      const key = canonical(normalize(row.name), p?.aliases ?? {});
      if (!only || row === only) {
        row.key = key;
        row.refresh(matches.has(key) || preceding.has(key), matches.get(key), p?.aliasRevision);
        if (only) break;
      }
      if (!row.completed && selected.has(index)) preceding.add(key);
    }
    add.disabled = busy || !selected.size;
    add.textContent = t("importAdd", { count: selected.size });
  }
  async function showReview(proposals, local = false) {
    const p = projection();
    if (!current() || !p) return;
    localReview = local;
    const pausedItems = new Set(paused());
    const grouped = new Map();
    for (const row of proposals) {
      const itemKey = canonical(normalize(row.name), p.aliases);
      if (!itemKey) continue;
      const previous = grouped.get(itemKey);
      if (previous) {
        combineIngredient(previous, row);
      } else grouped.set(itemKey, { ...row, key: itemKey });
    }
    rows = [...grouped.values()]; selected = new Set(rows.keys());
    reviewList.replaceChildren(...rows.map((row, index) => {
      const checkbox = el("input", { type: "checkbox", checked: true,
        onchange: () => { if (checkbox.checked) selected.add(index); else selected.delete(index); refreshRows(); update(); } });
      const labelName = el("strong", {}, row.name), labelQuantity = el("span", { class: "helper" }), availability = el("span", { class: "helper" });
      const adjustment = el("div", {});
      const offerTotal = (listed, aliasRevision) => {
        const version = JSON.stringify(listed);
        const confirm = () => run(async () => {
          const latest = projection(), matches = indexedRows(latest), target = matches.get(row.key);
          if (!target || latest.aliasRevision !== aliasRevision || JSON.stringify(target) !== version) {
            refreshRows({ p: latest, matches }); error.textContent = t("captureChanged"); return;
          }
          const payload = edit(target, { quantity: decimal(row.quantity), unit: row.unit }, Date.now());
          payload.expected = rowRevisions(target);
          committing = true; update();
          try {
            const saved = await setTotal(payload);
            if (!current()) return;
            refreshRows();
            if (!saved) error.textContent = t("captureChanged");
            await finished();
          } finally { committing = false; }
        });
        adjustment.append(button(t("captureSetTotal"), () => {
          adjustment.replaceChildren(el("p", {}, t("captureConfirm", { name: listed.facts.name,
            current: quantityText(listed.facts), total: quantityText(row) })),
            button(t("cancel"), () => refreshRows({ only: row })), button(t("captureSetTotal"), confirm, "primary"));
        }));
      };
      row.refresh = (existing, match, aliasRevision) => {
        adjustment.replaceChildren();
        checkbox.disabled = !!existing || !!row.completed;
        if (existing || row.completed) { selected.delete(index); checkbox.checked = false; }
        if (existing) checkbox.setAttribute("data-existing", "true"); else checkbox.removeAttribute("data-existing");
        labelName.textContent = row.name;
        labelQuantity.textContent = row.quantity == null ? "" : quantityText(row);
        availability.textContent = row.completed ? t("importAccepted") : existing ? t("importAlreadyOnList") : "";
        if (!existing && !row.completed && pausedItems.has(row.key)) availability.textContent = t("capturePaused");
        if (!row.completed && match?.facts.quantity != null) {
          const listed = match.facts, gap = shortfall(row, listed);
          if (gap && setTotal && !isChecked(match) && row.quantity <= 1e9) offerTotal(match, aliasRevision);
          availability.textContent = t("captureListed", { amount: quantityText(listed) });
          if (gap) availability.textContent += " · " + t("captureGap", { amount: quantityText(gap) });
        }
      };
      const correction = el("details", { class: "receipt-line-correction" },
        el("summary", {}, t("receipt_correct_line")),
        mode === "photo" ? el("a", { href: blobUrl, target: "_blank", rel: "noopener" }, t("receipt_compare")) : null,
        el("label", { class: "label" }, t("name"), el("input", { class: "field", value: row.name, maxlength: 500,
          oninput: event => { row.name = event.target.value; refreshRows(); } })),
        el("label", { class: "label" }, t("quantity"), el("input", { class: "field", type: "number", min: 0, step: "any", value: row.quantity ?? "",
          oninput: event => { row.quantity = event.target.value === "" ? null : Number(event.target.value); if (row.quantity !== null && !row.unit) row.unit = "PIECE"; refreshRows({ only: row }); } })),
        el("label", { class: "label" }, t("unit"), el("select", { class: "field", onchange: event => { row.unit = event.target.value; refreshRows({ only: row }); } },
          units.map(value => el("option", { value, selected: value === row.unit || null }, t(value))))),
        el("label", { class: "label" }, t("note"), el("input", { class: "field", value: row.note ?? "", maxlength: 8000, oninput: event => { row.note = event.target.value || null; } })));
      row.controls = correction.querySelectorAll("input, select, button");
      return el("li", {}, el("label", { class: "check-row" }, checkbox, el("span", {}, labelName, labelQuantity,
        row.original.trim() === row.name.trim() ? null : el("span", { class: "helper" }, row.original), availability)), adjustment, correction);
    }));
    refreshRows({ p });
    empty.hidden = rows.length > 0; review.hidden = false; stopCamera(); update();
    reviewHeading.focus({ preventScroll: true }); dialog.scrollTop = 0;
  }
  function readMarkdown(text = markdown.value) {
    const document = markdownDocument(text, packs);
    return showReview(document.entries.map(line => ingredient(line, packs)).filter(Boolean), true);
  }
  // An input that keeps its file reports no change when the same, corrected file is chosen again.
  function takeFile(input) { const [file] = input.files; input.value = ""; return file; }
  markdownFile.addEventListener("change", () => run(async () => {
    const file = takeFile(markdownFile); if (!file) return;
    requireThat(file.size <= 120000, "importTooLarge");
    let text; try { text = new TextDecoder("utf-8", { fatal: true }).decode(await file.arrayBuffer()); } catch { throw new Problem("importMarkdownInvalid"); }
    if (!current()) return; markdown.value = text; await readMarkdown();
  }));
  photoFile.addEventListener("change", () => run(async () => {
    const file = takeFile(photoFile); if (!file) return;
    if (blobUrl) URL.revokeObjectURL(blobUrl);
    image = null; blobUrl = null;
    preview.removeAttribute("src"); preview.hidden = true;
    const prepared = await preparePhoto(file);
    if (current()) showPhoto(prepared);
  }));
  const connection = el("form", { onsubmit: event => {
    event.preventDefault(); run(async () => {
      const credential = key.value; key.value = "";
      model.connect({ endpoint: endpoint.value, model: modelName.value, apiKey: credential, allowLocalHttp: httpConsent.checked, limit: Number(limit.value) });
      working.textContent = t("importChecking");
      await model.check();
    });
  } },
  el("label", { class: "label", for: endpoint.id }, t("importModelEndpointLabel")), endpoint,
  el("label", { class: "label", for: modelName.id }, t("importModelName")), modelName,
  el("label", { class: "label", for: key.id }, t("importModelKey")), key,
  consentLabel,
  el("label", { class: "label", for: limit.id }, t("importModelLimit")), limit,
  el("p", { class: "helper" }, t("importModelMemory")), el("button", { type: "submit", class: "secondary" }, t("importConnectModel")));
  for (const field of [endpoint, modelName, key, limit, httpConsent]) field.addEventListener("input", () => { model.disconnect(); stopCamera(); update(); });
  const serverDetails = el("p", { class: "helper" }), textServerDetails = el("p", { class: "helper" });
  const textServerDescription = el("p", { class: "helper" }, t("serverAiPrivacy"));
  const serverDescription = el("p", { class: "helper" }, t("serverAiPrivacy"));
  if (server) model.settings().then(settings => {
    if (!current()) return;
    const selected = settings.profiles.find(p => p.id === settings.selected);
    serverDescription.textContent = t("serverAiPrivacy") + (selected ? " " + selected.label + ". " + t(selected.isLocal ? "serverAiLocal" : "serverAiExternal") : ""); textServerDescription.textContent = serverDescription.textContent;
    serverDetails.textContent = textServerDetails.textContent = selected ? selected.model + " · " + selected.imageModel + " · " + selected.baseUrl : ""; update();
  }).catch(problem => { if (current()) fail(problem); });
  const modelSection = server ? el("section", {}, serverDescription, el("details", {}, el("summary", {}, t("serverAiDetails")), serverDetails)) : origins.length ? el("details", { open: true }, el("summary", {}, t("importModelConnectionTitle")),
    el("p", { class: "helper" }, t("importAllowedOrigins", { origins: origins.join(", ") })), connection) : el("p", { class: "helper" }, t("importNoModelOrigins"));
  const startCamera = button(t("importTakePhoto"), () => run(async () => {
    camera = new PhotoCamera(); video.hidden = false; capture.hidden = false;
    try { cameraReady = await camera.start(video); if (!current()) stopCamera(); }
    catch { stopCamera(); throw new Problem("importCameraFailed"); }
  }));
  const capture = button(t("importCapturePhoto"), () => run(() => { try { showPhoto(camera.capture()); } finally { stopCamera(); } })); capture.hidden = true;
  const readPhoto = button(t("importReadPhoto"), () => run(async () => {
    if (server && !model.status.verified) { working.textContent = t("importChecking"); await model.check(); }
    working.textContent = t("importReading");
    const proposed = await model.read(image); if (current()) await showReview(proposed);
  }), "primary");
  markdownPane.append(el("p", {}, t("importMarkdownHelp")), el("label", { class: "label", for: markdown.id }, t("importMarkdownText")), markdown,
    el("details", { class: "file-disclosure" }, el("summary", {}, t("importMarkdownFile")),
      el("label", { class: "visually-hidden", for: markdownFile.id }, t("importMarkdownFile")), markdownFile),
    button(t("importReview"), () => run(readMarkdown), "primary"));
  photoPane.append(el("p", {}, t("importPhotoHelp")), modelSection, status,
    el("label", { class: "label", for: photoFile.id }, t("importChoosePhoto")), photoFile, startCamera, video, capture, preview, readPhoto);
  const empty = el("p", {}, t("importEmpty"));
  const back = button(t("importBack"), () => { rows = []; selected.clear(); review.hidden = true; update(); });
  const add = button(t("importAdd", { count: 0 }), () => run(async () => {
    committing = true; update();
    try {
      const p = projection();
      if (!current() || !p) return;
      refreshRows({ p });
      // An item someone added meanwhile is left alone rather than having its quantity raised.
      requireThat(rows.filter((row, index) => selected.has(index)).every(row => row.name.trim() && row.name.length <= 500 &&
        (row.quantity === null || Number.isFinite(row.quantity) && row.quantity >= 0)), "importFailed");
      const added = indexedRows(p), submitting = rows.filter((row, index) => selected.has(index) && !row.completed && !added.has(row.key)), items = submitting.map(row => ({
        key: row.key, name: row.name, rawText: row.original.slice(0, 1000), note: row.note,
        quantity: row.quantity === null ? null : decimal(row.quantity), unit: row.unit,
      }));
      let outcomes = null;
      if (items.length) outcomes = await send(items, results => {
        for (const result of results) if (["applied", "merged", "no_op"].includes(result.outcome)) {
          const row = submitting[result.index]; if (row) { row.completed = true; selected.delete(rows.indexOf(row)); }
        }
        refreshRows();
        importProgress.textContent = t("importProgress", { count: rows.filter(row => row.completed).length });
      });
      if (outcomes?.results?.some(result => !["applied", "merged", "no_op"].includes(result.outcome))) {
        throw new Problem("importFailed");
      }
      if (current()) { closeDialog(); await finished(); }
    } finally { committing = false; }
  }), "primary");
  review.append(reviewHeading, reviewHelp, importProgress, reviewPhoto, reviewList, empty);
  const readText = server ? button(t("importRecipeText"), () => run(async () => {
    working.textContent = t("importReading");
    await showReview(await model.text(recipeText.value));
  }), "primary") : null;
  const excerptLimit = el("p", { role: "alert", hidden: true }, t("importTooLarge"));
  const localText = button(t("captureLocal"), () => run(() => readMarkdown(recipeText.value)));
  recipeText.addEventListener("input", update);
  if (server) textPane.append(el("p", {}, t("importRecipeTextHelp")), textServerDescription,
    el("details", {}, el("summary", {}, t("serverAiDetails")), textServerDetails), recipeText, excerptLimit, readText, localText);
  root.append(el("h2", {}, t("importTitle")), controls, markdownPane, photoPane, textPane, review, working, error, el("div", { class: "button-row" }, cancel, back, add));
  const guard = event => { if (committing) { event.preventDefault(); event.stopImmediatePropagation(); } };
  dialog.addEventListener("cancel", guard, true);
  openDialog(root, () => {
    closed = true; model.disconnect(); stopCamera(); image = null;
    if (blobUrl) URL.revokeObjectURL(blobUrl); blobUrl = null;
    preview.removeAttribute("src"); recipeText.value = ""; key.value = ""; markdown.value = ""; photoFile.value = ""; markdownFile.value = "";
    dialog.removeEventListener("cancel", guard, true);
  }, () => {
    if (busy || !rows.length) return;
    const p = projection();
    // A feed echo of an unacknowledged batch must leave its retry available.
    if (p && rows.some(row => !row.completed && row.key !== canonical(normalize(row.name), p.aliases))) refreshRows({ p });
  });
  update(); markdown.focus();
}
