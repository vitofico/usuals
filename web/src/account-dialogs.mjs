import { problemKey } from "./client.mjs";
import { keepFocus, markInvalid } from "./dialog-focus.mjs";

/** Account forms use explicit lifecycle callbacks and never retain the signed-in account. */
export function accountDialogs({ el, button, t, paragraph, api, openDialog: showDialog, closeDialog, getGeneration, getAccount, getDictionary, loadAccount, leaveAccount, showNewUser, clearNotice, notice, requireThat, date }) {
  let serial = 0, active = null;
  const ticket = () => ({ generation: getGeneration(), serial: ++serial });
  const alive = own => own.generation === getGeneration() && own.serial === active;
  function openDialog(content, cancel = null) {
    active = serial;
    const own = active;
    showDialog(content, () => { if (active === own) active = null; }, null, cancel);
  }
  const verbatim = { autocapitalize: "none", spellcheck: false };
  /** Shows and hides what is typed in these password fields. A typo in a new password locks the person out. */
  function reveal(...inputs) {
    const show = visible => {
      for (const input of inputs) input.type = visible ? "text" : "password";
      toggle.setAttribute("aria-pressed", String(visible));
    };
    const toggle = button(t("showPassword"), () => show(inputs[0].type === "password"), "text-button", { "aria-pressed": false });
    return { toggle, hide: () => show(false) };
  }
  /** The session has started, so a failure now says nothing about what was typed: only loading is tried again. */
  async function openAccount() {
    clearNotice();
    try { await loadAccount(); }
    catch (e) { if (e.code !== "locked") notice("serverUnavailable", true, {}, [t("retry"), openAccount]); }
  }
  function passwordValid(value) {
    const length = [...value].length;
    return length >= 15 && length <= 128 && !/[\u0000-\u001f\u007f-\u009f]/.test(value);
  }
  function usernameValid(value) {
    return /^[a-zA-Z0-9._-]{3,64}$/.test(value);
  }
  function localAuthDialog(activation = false) {
    const username = el("input", { id: "local-username", class: "field", autocomplete: "username", minlength: 3, maxlength: 64, required: true, ...verbatim }),
      password = el("input", { id: "local-password", class: "field", type: "password",
        autocomplete: activation ? "new-password" : "current-password", required: true, ...verbatim }),
      shown = reveal(password),
      secret = activation ? el("input", { id: "local-setup", class: "field", type: "password", autocomplete: "off", required: true }) : null,
      error = el("p", { class: "dialog-error", role: "alert" }),
      submit = el("button", { type: "submit", class: "primary" }, t(activation ? "activate" : "localSignIn")),
      own = ticket();
    openDialog(el("form", {
      onsubmit: async (event) => {
        event.preventDefault();
        if (submit.disabled) return;
        const restoreFocus = keepFocus(submit);
        submit.disabled = true;
        shown.hide();
        try {
          const name = username.value.trim();
          requireThat(usernameValid(name), "invalidUsername");
          if (activation) requireThat(passwordValid(password.value), "invalidPassword");
          const challenge = await api("/auth/local/challenge");
          if (!alive(own)) return;
          await api("/auth/local/" + (activation ? "activate" : "login"), {
            method: "POST",
            csrf: challenge.csrfToken,
            body: { username: name, password: password.value, ...(secret ? { setupToken: secret.value } : {}) },
            status: 204,
          });
          password.value = "";
          if (secret) secret.value = "";
          if (!alive(own)) return;
          closeDialog();
          await openAccount();
        } catch (e) {
          if (!alive(own)) return;
          error.textContent = t(e.code === "unauthenticated" ? "localLoginFailed" : problemKey(e, getDictionary()));
          markInvalid([username, password], error, { invalidUsername: username, invalidPassword: password }[e.code]);
        } finally {
          submit.disabled = false;
          restoreFocus();
        }
      },
    },
    el("h2", {}, t(activation ? "activateAccount" : "localSignIn")),
    paragraph(activation ? "activationText" : "localSignInText"),
    el("label", { class: "label", for: "local-username" }, t("username")),
    username,
    ...(secret ? [el("label", { class: "label", for: "local-setup" }, t("setupToken")), secret] : []),
    el("label", { class: "label", for: "local-password" }, t(activation ? "newAccountPassword" : "accountPassword")),
    password,
    shown.toggle,
    ...(activation ? [paragraph("passwordHelp", "helper")] : []),
    error,
    el("div", { class: "button-row" }, button(t("cancel"), closeDialog), submit)));
  }
  function passwordDialog() {
    const current = el("input", { id: "current-account-password", type: "password", class: "field", autocomplete: "current-password", required: true, ...verbatim }),
      next = el("input", { id: "new-account-password", type: "password", class: "field", autocomplete: "new-password", required: true, ...verbatim }),
      shown = reveal(current, next),
      error = el("p", { class: "dialog-error", role: "alert" }),
      submit = el("button", { type: "submit", class: "primary" }, t("changePassword")),
      own = ticket();
    openDialog(el("form", {
      onsubmit: async (event) => {
        event.preventDefault();
        if (submit.disabled) return;
        const restoreFocus = keepFocus(submit);
        submit.disabled = true;
        shown.hide();
        try {
          requireThat(passwordValid(next.value), "invalidPassword");
          await api("/auth/local/password", {
            method: "POST",
            csrf: getAccount().csrfToken,
            body: { currentPassword: current.value, newPassword: next.value },
            status: 204,
          });
          current.value = "";
          next.value = "";
          if (!alive(own)) return;
          await leaveAccount();
          notice("passwordChanged");
        } catch (e) {
          let problem = e;
          // The server answers a wrong current password and an ended sign-in alike.
          if (e.code === "unauthenticated" && alive(own)) {
            problem = await api("/api/me").then(() => ({ code: "currentPasswordWrong" }), (ended) => ended);
            if (problem.code === "unauthenticated" && alive(own)) { await leaveAccount(problem.code); return; }
          }
          if (!alive(own)) return;
          error.textContent = t(problemKey(problem, getDictionary()));
          markInvalid([current, next], error, { currentPasswordWrong: current, invalidPassword: next }[problem.code]);
        } finally {
          submit.disabled = false;
          restoreFocus();
        }
      },
    },
    el("h2", {}, t("changePassword")),
    paragraph("passwordHelp"),
    el("label", { class: "label", for: "current-account-password" }, t("currentAccountPassword")),
    current,
    el("label", { class: "label", for: "new-account-password" }, t("newAccountPassword")),
    next,
    shown.toggle,
    error,
    el("div", { class: "button-row" }, button(t("cancel"), closeDialog), submit)));
  }
  function localUserDialog() {
    const username = el("input", { id: "create-username", class: "field", autocomplete: "off", minlength: 3, maxlength: 64, required: true, ...verbatim }),
      name = el("input", { id: "create-display-name", class: "field", autocomplete: "off", maxlength: 160, required: true }),
      error = el("p", { class: "dialog-error", role: "alert" }),
      submit = el("button", { type: "submit", class: "primary" }, t("create")),
      own = ticket();
    openDialog(el("form", {
      onsubmit: async (event) => {
        event.preventDefault();
        if (submit.disabled) return;
        const restoreFocus = keepFocus(submit);
        submit.disabled = true;
        try {
          const login = username.value.trim();
          requireThat(usernameValid(login), "invalidUsername");
          const result = await api("/api/admin/local-users", {
            method: "POST",
            status: 201,
            body: { username: login, displayName: name.value.trim() },
            csrf: getAccount().csrfToken,
          });
          if (!alive(own)) return;
          closeDialog();
          await showNewUser(result.user);
          if (own.generation === getGeneration() && own.serial === serial) secretDialog(result);
        } catch (e) {
          if (!alive(own)) return;
          error.textContent = t(problemKey(e, getDictionary()));
          markInvalid([username], error, { invalidUsername: username, username_taken: username }[e.code]);
        } finally {
          submit.disabled = false;
          restoreFocus();
        }
      },
    },
    el("h2", {}, t("createLocalUser")),
    paragraph("createUserText"),
    el("label", { class: "label", for: "create-username" }, t("username")),
    username,
    paragraph("usernameHelp", "helper"),
    el("label", { class: "label", for: "create-display-name" }, t("displayName")),
    name,
    error,
    el("div", { class: "button-row" }, button(t("cancel"), closeDialog), submit)));
  }
  function secretDialog(result) {
    const secret = el("input", { id: "one-use-secret", class: "field", readonly: true, value: result.setupToken, autocomplete: "off", spellcheck: false }),
      status = el("p", { class: "helper", role: "status" });
    let copied = false;
    const close = () => { secret.value = ""; closeDialog(); };
    // It cannot be shown again, so Escape works only once it has been copied.
    openDialog(el("div", {},
      el("h2", {}, t("activationSecretTitle")),
      el("p", { class: "lede" }, t("activationSecretText", { date: date(result.expiresAt) })),
      el("p", { class: "account-name" }, t("username"), " · ", result.user.username),
      el("label", { class: "label", for: "one-use-secret" }, t("setupToken")),
      secret,
      status,
      el("div", { class: "button-row" },
        button(t("close"), close),
        button(t("copyText"), async () => {
          try {
            await navigator.clipboard.writeText(secret.value);
            copied = true;
            status.textContent = t("textCopied");
          } catch { secret.focus(); secret.select(); status.textContent = t("copySelected"); }
        }, "primary"))), () => copied ? close() : false);
  }
  return { localAuthDialog, passwordDialog, localUserDialog, secretDialog };
}
