import { historyTrips } from "./shopping.mjs";
import { categories } from "./categories.mjs";

export function aisleOrder(saved, shop) {
  const order = saved?.find(([name]) => name === shop)?.[1] ?? [];
  return [...new Set([...order.filter(id => categories.includes(id)), ...categories])];
}

export function purchaseTable(projection) {
  const data = [["shop_utc", "picked_utc", "name", "quantity", "unit", "store"]];
  const iso = timestamp => new Date(timestamp).toISOString();
  for (const trip of historyTrips(projection))
    for (const item of trip.items)
      data.push([iso(trip.closedAt), iso(item.boughtAt), item.name, item.quantity, item.unit, item.store]);
  const quote = value => {
    const text = String(value ?? "");
    const literal = /^\s*[=+@-]/.test(text) ? "'" + text : text;
    return '"' + literal.replaceAll('"', '""') + '"';
  };
  return data.map(row => row.map(quote).join(",")).join("\r\n") + "\r\n";
}

export function downloadPurchases(projection) {
  const url = URL.createObjectURL(new Blob([purchaseTable(projection)], { type: "text/csv;charset=utf-8" }));
  const link = document.createElement("a");
  link.download = "usuals.csv";
  link.href = url;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
}

export class ShoppingBaseline {
  constructor(rows) { this.seen = new Set(rows.map(row => row.id)); }
  additions(visibleNeeded) { return visibleNeeded.filter(row => !this.seen.has(row.id)); }
  mark(row) { this.seen.add(row.id); }
}
