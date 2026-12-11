/** Account forms use explicit lifecycle callbacks and never retain the signed-in account. */
export function accountDialogs({ el, button, t, paragraph, api, openDialog: showDialog, closeDialog, getGeneration, getAccount, getDictionary, loadAccount, leaveAccount, render, clearNotice, notice, requireThat, date }) {
  let serial = 0, active = null;
  const ticket = () => ({ generation: getGeneration(), serial: ++serial });
  const alive = own => own.generation === getGeneration() && own.serial === active;
  function openDialog(content) {
    active = serial;
    const own = active;
    showDialog(content, () => { if (active === own) active = null; });
  }
  function passwordValid(value) {
    const length = [...value].length;
    return length >= 15 && length <= 128 && !/[\u0000-\u001f\u007f-\u009f]/.test(value);
  }
  function usernameValid(value) {
    return /^[a-zA-Z0-9._-]{3,64}$/.test(value);
  }
  function localAuthDialog(activation = false) {
    const username = el("input", { id: "local-username", class: "field", autocomplete: "username", minlength: 3, maxlength: 64, required: true }),
      password = el("input", { id: "local-password", class: "field", type: "password",
        autocomplete: activation ? "new-password" : "current-password", required: true }),
      secret = activation ? el("input", { id: "local-setup", class: "field", type: "password", autocomplete: "off", required: true }) : null,
      error = el("p", { class: "dialog-error", role: "alert" }),
      submit = el("button", { type: "submit", class: "primary" }, t(activation ? "activate" : "localSignIn")),
      own = ticket();
    openDialog(el("form", {
      onsubmit: async (event) => {
        event.preventDefault();
        if (submit.disabled) return;
        submit.disabled = true;
        try {
          requireThat(usernameValid(username.value), "invalidUsername");
          if (activation) requireThat(passwordValid(password.value), "invalidPassword");
          const challenge = await api("/auth/local/challenge");
          if (!alive(own)) return;
          requireThat(challenge.expiresAt > Date.now());
          await api("/auth/local/" + (activation ? "activate" : "login"), {
            method: "POST",
            csrf: challenge.csrfToken,
            body: { username: username.value, password: password.value, ...(secret ? { setupToken: secret.value } : {}) },
            status: 204,
          });
          password.value = "";
          if (secret) secret.value = "";
          if (!alive(own)) return;
          closeDialog();
          clearNotice();
          await loadAccount();
        } catch (e) {
          if (!alive(own)) return;
          error.textContent = t(e.code === "unauthenticated" ? "localLoginFailed" : getDictionary()[e.code] ? e.code : "serverUnavailable");
        } finally {
          submit.disabled = false;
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
    ...(activation ? [paragraph("passwordHelp", "helper")] : []),
    error,
    el("div", { class: "button-row" }, button(t("cancel"), closeDialog), submit)));
  }
  function passwordDialog() {
    const current = el("input", { id: "current-account-password", type: "password", class: "field", autocomplete: "current-password", required: true }),
      next = el("input", { id: "new-account-password", type: "password", class: "field", autocomplete: "new-password", required: true }),
      error = el("p", { class: "dialog-error", role: "alert" }),
      submit = el("button", { type: "submit", class: "primary" }, t("changePassword")),
      own = ticket();
    openDialog(el("form", {
      onsubmit: async (event) => {
        event.preventDefault();
        if (submit.disabled) return;
        submit.disabled = true;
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
          if (alive(own)) error.textContent = t(getDictionary()[e.code] ? e.code : "serverUnavailable");
        } finally {
          submit.disabled = false;
        }
      },
    },
    el("h2", {}, t("changePassword")),
    paragraph("passwordHelp"),
    el("label", { class: "label", for: "current-account-password" }, t("currentAccountPassword")),
    current,
    el("label", { class: "label", for: "new-account-password" }, t("newAccountPassword")),
    next,
    error,
    el("div", { class: "button-row" }, button(t("cancel"), closeDialog), submit)));
  }
  function localUserDialog() {
    const username = el("input", { id: "create-username", class: "field", autocomplete: "off", minlength: 3, maxlength: 64, required: true }),
      name = el("input", { id: "create-display-name", class: "field", autocomplete: "off", maxlength: 160, required: true }),
      error = el("p", { class: "dialog-error", role: "alert" }),
      submit = el("button", { type: "submit", class: "primary" }, t("create")),
      own = ticket();
    openDialog(el("form", {
      onsubmit: async (event) => {
        event.preventDefault();
        if (submit.disabled) return;
        submit.disabled = true;
        try {
          requireThat(usernameValid(username.value), "invalidUsername");
          const result = await api("/api/admin/local-users", {
            method: "POST",
            status: 201,
            body: { username: username.value, displayName: name.value.trim() },
            csrf: getAccount().csrfToken,
          });
          if (!alive(own)) return;
          closeDialog();
          await render();
          if (own.generation === getGeneration() && own.serial === serial) secretDialog(result);
        } catch (e) {
          if (alive(own)) error.textContent = t(getDictionary()[e.code] ? e.code : "serverUnavailable");
        } finally {
          submit.disabled = false;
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
    const secret = el("input", { id: "one-use-secret", class: "field", readonly: true, value: result.setupToken, autocomplete: "off", spellcheck: false });
    openDialog(el("div", {},
      el("h2", {}, t("activationSecretTitle")),
      el("p", { class: "lede" }, t("activationSecretText", { date: date(result.expiresAt) })),
      el("label", { class: "label", for: "one-use-secret" }, t("setupToken")),
      secret,
      el("div", { class: "button-row" }, button(t("close"), () => {
        secret.value = "";
        closeDialog();
      }))));
  }
  return { localAuthDialog, passwordDialog, localUserDialog, secretDialog };
}
