// Mirrors :smart CategoryClassifier over the category seeds of the input-language packs (assets/input-language.json).
import { normalize } from "./identity.mjs";
import { words } from "./import.mjs";

export const categories = ["PRODUCE", "DAIRY", "BAKERY", "MEAT", "FISH", "FROZEN", "PANTRY", "DRINKS", "SNACKS",
  "HOUSEHOLD", "PERSONAL_CARE", "OTHER"];

/** Longer phrases win over the words inside them, so "frozen peas" is Frozen even though "peas" is Produce. */
export function categoryClassifier(packs) {
  const unique = new Map();
  for (const category of categories)
    for (const word of words(packs ?? [], `category.${category}`)) {
      const key = normalize(word);
      if (key && !unique.has(`${category} ${key}`)) unique.set(`${category} ${key}`, { key, category });
    }
  const length = (key) => key.split(" ").length;
  const order = [...unique.values()].sort((a, b) => length(b.key) - length(a.key) || b.key.length - a.key.length ||
    categories.indexOf(a.category) - categories.indexOf(b.category));
  const ranks = new Map();
  order.forEach(({ key }, rank) => { if (!ranks.has(key)) ranks.set(key, rank); });
  const longest = order.length ? length(order[0].key) : 0;
  return (name, override = null) => {
    if (categories.includes(override)) return override;
    // A name has a handful of phrases and the packs hundreds of seeds, so look its phrases up instead of trying each seed.
    const parts = normalize(name).split(" ");
    let best = Infinity;
    for (let from = 0; from < parts.length; from++)
      for (let to = from + 1; to <= Math.min(parts.length, from + longest); to++)
        best = Math.min(best, ranks.get(parts.slice(from, to).join(" ")) ?? Infinity);
    return order[best]?.category ?? "OTHER";
  };
}

/** Category groups in aisle order, each keeping the rows' own order. */
export function groupByCategory(rows, categoryOf, order = categories) {
  const groups = new Map();
  for (const row of rows) {
    const category = categoryOf(row);
    if (!groups.has(category)) groups.set(category, []);
    groups.get(category).push(row);
  }
  return [...groups].sort(([a], [b]) => order.indexOf(a) - order.indexOf(b));
}
