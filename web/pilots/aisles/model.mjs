// Synthetic, memory-only experiments. No phone or account data enters this module.
export const defaultOrder = ["produce", "dairy", "bakery", "pantry"];
export function suggestedOrder(store, shops) {
  const relevant = shops.filter(shop => shop.some(row => row.store === store));
  if (!store || relevant.length < 3) return null;
  let previous;
  for (const shop of relevant.slice(-3)) {
    if (shop.some(row => row.store !== store || !row.confirmed || !Number.isFinite(row.checkedAt))) return null;
    const checks = [...shop].sort((a, b) => a.checkedAt - b.checkedAt);
    const order = [];
    for (const [index, row] of checks.entries()) {
      if (row.checkedAt === checks[index - 1]?.checkedAt || !defaultOrder.includes(row.category)) return null;
      if (row.category !== order.at(-1)) order.push(row.category);
    }
    if (order.length !== defaultOrder.length || new Set(order).size !== defaultOrder.length) return null;
    if (previous && previous.some((category, i) => order[i] !== category)) return null;
    previous = order;
  }
  return previous;
}

export function sampleShops(mixed) {
  return [1, 2, 3].map(day => ["bakery", "produce", "pantry", "dairy"].map((category, i) => ({
    store: "Market A", confirmed: true, category,
    checkedAt: day * 100 + (mixed && day === 2 ? 3 - i : i),
  })));
}

export class Sweep {
  checked = new Set();
  passed = [];
  history = [];
  constructor(ids) { this.ids = [...ids]; }
  get target() {
    return [...this.ids.filter(id => !this.passed.includes(id)), ...this.passed]
      .find(id => this.ids.includes(id) && !this.checked.has(id));
  }
  act(action, id) {
    if (!this.ids.includes(id) || this.checked.has(id)) return false;
    this.history.push({ action, id, passed: this.passed });
    if (action === "pass") this.passed = [...this.passed.filter(value => value !== id), id];
    else this.checked.add(id);
    return true;
  }
  undo() {
    const last = this.history.pop();
    if (!last) return;
    if (last.action === "check") this.checked.delete(last.id);
    this.passed = last.passed;
  }
}

// A reordered list may change the next target between touch-down and click.
export function bindTarget(button, target, commit) {
  let held;
  button.addEventListener("pointerdown", () => { held = target(); });
  button.addEventListener("pointercancel", () => { held = undefined; });
  button.addEventListener("click", event => {
    const selected = event.detail === 0 ? target() : held;
    held = undefined;
    if (selected !== undefined) commit(selected);
  });
}
