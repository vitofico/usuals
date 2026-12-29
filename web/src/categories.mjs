// Mirrors :smart CategoryClassifier over the category seeds of the input-language packs (assets/input-language.json).
import { normalize } from "./identity.mjs";
import { words } from "./import.mjs";

export const categories = ["PRODUCE", "DAIRY", "BAKERY", "MEAT", "FISH", "FROZEN", "PANTRY", "DRINKS", "SNACKS",
  "HOUSEHOLD", "PERSONAL_CARE", "OTHER"];

/**
 * The longest phrase decides, so "frozen peas" is Frozen even though "peas" is Produce. Among equals the one that names
 * the product does: the last, as in "strawberry jam", unless a joiner makes the rest a detail, as in "yogur de fresa".
 */
export function categoryClassifier(packs) {
  // A phrase two categories share keeps the earlier one.
  const seeds = new Map();
  for (const category of categories)
    for (const word of words(packs ?? [], `category.${category}`)) {
      const key = normalize(word);
      if (key && !seeds.has(key)) seeds.set(key, category);
    }
  const longest = Math.max(0, ...[...seeds.keys()].map((key) => key.split(" ").length));
  const joiners = new Set([...words(packs ?? [], "connectors"), ...words(packs ?? [], "product-joiners")].map(normalize));
  /** The first normalized word, from `after` on, that a joiner turns into a detail. Joiners may be filler, so the name is read raw. The first word joins nothing: "a tomato soup". */
  const detailStart = (name, after) => {
    const spoken = name.split(/[^\p{L}\p{M}\p{Nd}]+/u).filter(Boolean);
    return spoken.flatMap((word, index) => index && joiners.has(normalize(word)) ? [normalize(spoken.slice(0, index).join(" ")).split(" ").length] : [])
      .find((count) => count >= after) ?? Infinity;
  };
  return (name, override = null) => {
    if (categories.includes(override)) return override;
    // A name has a handful of phrases and the packs hundreds of seeds, so look its phrases up instead of trying each seed.
    const parts = normalize(name).split(" ");
    for (let size = Math.min(parts.length, longest); size > 0; size--) {
      const found = [];
      for (let from = 0; from + size <= parts.length; from++) {
        const category = seeds.get(parts.slice(from, from + size).join(" "));
        if (category) found.push({ from, category });
      }
      if (!found.length) continue;
      const end = found.length === 1 ? Infinity : detailStart(name, found[0].from + size);
      return found.filter(({ from }) => from < end).at(-1).category;
    }
    return "OTHER";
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
