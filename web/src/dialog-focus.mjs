/** Keeps the original trigger across nested dialogs, including a list refresh while one is open. */
export class DialogFocus {
  opener = null;

  remember({ nested, activeElement, scope }) {
    if (!nested) {
      this.opener = activeElement;
      this.scope = scope;
    }
  }

  restore(fallback, scope) {
    const opener = this.opener;
    this.opener = null;
    const available = (node) => node?.isConnected && !node.disabled && !node.hidden;
    const original = scope === this.scope ? opener : null;
    const substitute = original?.id && !original.isConnected ? original.ownerDocument?.getElementById(original.id) : null;
    const target = [original, substitute, fallback].find(node => available(node) && !node.closest?.("[hidden]"));
    target?.focus({ preventScroll: true });
  }
}

/**
 * Disabling the focused control drops focus to the page. The returned function gives it back once the control works
 * again, unless it has moved on by itself.
 */
export function keepFocus({ ownerDocument: page }) {
  const held = page.activeElement;
  return () => {
    if (held?.isConnected && [null, held, page.body].includes(page.activeElement)) held.focus({ preventScroll: true });
  };
}

/** Goes to the field an error is about and ties the text to it. Without a field, the marks of an earlier error go. */
export function markInvalid(fields, error, invalid = null) {
  error.id ||= "dialog-error";
  for (const field of fields) {
    if (field === invalid) {
      field.setAttribute("aria-invalid", "true");
      field.setAttribute("aria-describedby", error.id);
    } else for (const name of ["aria-invalid", "aria-describedby"]) field.removeAttribute(name);
  }
  invalid?.closest("details")?.setAttribute("open", "");
  invalid?.focus();
}

/** Native Escape uses the current dialog's cancel action, and never a previous dialog's. */
export class DialogCancellation {
  handler = null;

  set(handler = null) { this.handler = handler; }
  clear() { this.handler = null; }

  invoke(fallback) {
    const action = this.handler ?? fallback;
    this.clear();
    if (action() === false && !this.handler) this.handler = action;
  }
}
