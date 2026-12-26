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
