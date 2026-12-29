import { requireThat } from "./wire.mjs";
const headingKey = value => value.toLowerCase().normalize("NFD").replace(/\p{M}+/gu, "").trim().replace(/:$/, "");
const token = value => value.toLowerCase().replace(/ñ/g, "\u0000").normalize("NFD").replace(/\p{M}+/gu, "").replace(/\u0000/g, "ñ");
export const words = (packs, key) => packs.flatMap(p => (p[key] ?? "").split(",").map(x => x.trim()).filter(Boolean));
export const pairs = (packs, key) => new Map(words(packs, key).map(x => { const at = x.indexOf(":"); return [x.slice(0, at), x.slice(at + 1)]; }));
const clean = value => value.replace(/!\[[^\]]*\]\([^)]*\)/g, "").replace(/\[([^\]]+)\]\([^)]*\)/g, "$1")
  .replace(/<[^>]+>/g, " ").replace(/\*\*|__|`|\*|_/g, "").replace(/\s+/g, " ").trim();
const heading = value => { const m = /^(#{1,6})\s+(.+)$/.exec(value.trim()); return m && [m[1].length, clean(m[2].replace(/[# ]+$/, ""))]; };
const bullet = /^(?:[-+*•◦]|\d+[.)])\s+(.+)$/;
const entry = line => bullet.exec(line)?.[1] ?? (/^(?:\[[ xX]\]|[☐☑☒])\s*/.test(line) ? line : null);
export function markdownDocument(text, packs) {
  requireThat(typeof text === "string" && text.length <= 30000, "importTooLarge");
  const ingredients = new Set(words(packs, "ingredient-headings").map(headingKey)), ignored = new Set(words(packs, "ignored-recipe-headings").map(headingKey));
  const section = raw => { const name = clean(raw); return heading(raw) ?? (ingredients.has(headingKey(name)) || ignored.has(headingKey(name)) ? [2, name] : null); };
  const visible = [], lines = text.replace(/^\uFEFF/, "").split(/\r\n?|\n|\u2028|\u2029/);
  let fence = null, front = lines[0]?.trim() === "---" && lines.slice(1).some(line => line.trim() === "---");
  for (let index = 0; index < lines.length; index++) {
    const raw = lines[index], line = raw.trim();
    if (front) { if (index > 0 && line === "---") front = false; continue; }
    const marker = /^(?:`{3,}|~{3,})/.exec(line)?.[0];
    if (fence) { if (marker && marker[0] === fence[0] && marker.length >= fence.length && !line.slice(marker.length).trim()) fence = null; continue; }
    if (marker) { fence = marker; continue; }
    const previous = visible.at(-1);
    if (/^(?:={3,}|-{3,})$/.test(line) && previous?.trim() && entry(previous.trim()) === null && !heading(previous))
      visible[visible.length - 1] = (line[0] === "=" ? "# " : "## ") + previous.trim();
    else visible.push(raw);
  }
  const recipe = visible.some(x => { const h = section(x); return h && ingredients.has(headingKey(h[1])); });
  let title = null, ingredientDepth = null, ignoredDepth = null, accept = !recipe;
  const entries = [];
  for (const raw of visible) {
    const line = raw.trim(), h = section(line);
    if (h) {
      const [depth, name] = h, key = headingKey(name);
      if (!title && depth === 1 && !ingredients.has(key) && !ignored.has(key)) title = name;
      if (ingredients.has(key)) { ingredientDepth = depth; ignoredDepth = null; accept = true; }
      else if (ignored.has(key)) { ingredientDepth = null; ignoredDepth = depth; accept = false; }
      else if (ingredientDepth !== null && depth > ingredientDepth) accept = true;
      else if (ignoredDepth !== null && depth > ignoredDepth) accept = false;
      else { ingredientDepth = null; ignoredDepth = null; accept = !recipe; }
      continue;
    }
    if ((!accept && (recipe || !/^(?:\[ \]|☐)/.test(entry(line) ?? ""))) || !line || line.startsWith(">") || /^(?:-{3,}|\*{3,}|_{3,})$/.test(line)) continue;
    const item = entry(line) ?? line;
    if (!item || /^(?:\[[xX]\]|[☑☒])\s*/.test(item)) continue;
    const value = clean(item.replace(/^(?:\[ \]|☐)\s*/, ""));
    if (value && !/^https?:\/\/\S+$/i.test(value)) entries.push(value);
    requireThat(entries.length <= 150, "importTooLarge");
  }
  return { title, entries };
}
/** Unit words with how many of the stored unit one of them is: an etto is 100 g, a centilitre 10 ml. */
export const unitWords = packs => new Map([...pairs(packs, "units")].map(([word, value]) => {
  const [unit, factor = 1] = value.split(":"); return [word, { unit, factor: Number(factor) }];
}));
/** Rounded so that 0.55 dl reads 55 ml and not 55.00000000000001. */
export const measured = (amount, { unit, factor }) => ({ amount: factor === 1 ? amount : Math.round(amount * factor * 1000) / 1000, unit });
const vulgarFractions = { "½": .5, "¼": .25, "¾": .75, "⅓": 1 / 3, "⅔": 2 / 3, "⅛": .125, "⅜": .375, "⅝": .625, "⅞": .875 };
/** Reads "1/2", "1 1/2", "½" and "1½" off the front. Letters glued to it must be a unit or a measure, which `known` decides. */
export function leadingFraction(value, known) {
  const vulgar = /^(\d{0,6})\s*([½¼¾⅓⅔⅛⅜⅝⅞])/.exec(value), match = vulgar ?? /^(?:(\d{1,6})\s+)?(\d{1,3})\/(\d{1,3})(?=\s|$|[a-zA-Z])/.exec(value);
  if (!match) return null;
  const rest = value.slice(match[0].length), glued = !vulgar && /^\p{L}+/u.exec(rest)?.[0];
  if (glued && !known(token(glued)) || !vulgar && Number(match[3]) === 0) return null;
  const part = vulgar ? vulgarFractions[vulgar[2]] : Number(match[2]) / Number(match[3]);
  return { written: match[0], amount: Number(match[1] || 0) + part, rest: rest.trimStart() };
}
export const stripElision = word => word.replace(/^d['’](?=\p{L})/iu, "");
export const isChiliProduct = (tokens, index, connectors) =>
  token(tokens[index]) === "chili" && !connectors.has(token(tokens[index + 1] ?? ""));
export function ingredient(line, packs) {
  const original = line, numbers = pairs(packs, "numbers"), units = unitWords(packs), multipliers = pairs(packs, "multipliers"), measures = words(packs, "recipe-measures").map(x => x.split(" ")).sort((a,b) => b.length-a.length);
  const connectors = new Set(words(packs, "connectors"));
  let value = line.trim().replace(/^\.(?=\d)/, "0."), quantity = null, unit = null;
  const count = /^(.+?)\s+(?:·\s*)?[×x](\d+)$/iu.exec(value);
  if (count && Number(count[2]) > 0) { value = count[1]; quantity = Number(count[2]); unit = "PIECE"; }
  const fraction = leadingFraction(value, word => units.has(word) || measures.some(parts => parts.length === 1 && parts[0] === word));
  if (fraction) value = `${fraction.amount} ${fraction.rest}`;
  const tokens = value.split(/\s+/), prefix = /^(\d+(?:[.,]\d+)?)\s*([\p{L}]+)\b/iu.exec(value);
  if (prefix && units.has(token(prefix[2])) && !(token(prefix[2]) === "chili" && isChiliProduct(tokens, 1, connectors))) {
    ({ amount: quantity, unit } = measured(Number(prefix[1].replace(",", ".")), units.get(token(prefix[2])))); value = value.slice(prefix[0].length).trim();
  } else {
    const numeric = tokens[0]?.replace(",", "."), n = /^\d+(?:\.\d+)?$/.test(numeric) ? Number(numeric) : Number(numbers.get(token(tokens[0] ?? "")));
    if (Number.isFinite(n) && tokens.length > 1) {
      const second = token(tokens[1]), measure = measures.find(parts => parts.every((part,i) => token(tokens[i+1] ?? "") === part));
      if (units.has(second) && !isChiliProduct(tokens, 1, connectors)) { ({ amount: quantity, unit } = measured(n, units.get(second))); value = tokens.slice(2).join(" "); }
      else if (multipliers.has(second)) { quantity = n * Number(multipliers.get(second)); unit = "PIECE"; value = tokens.slice(2).join(" "); }
      else if (measure) value = tokens.slice(1 + measure.length).join(" ");
      else { quantity = n; unit = "PIECE"; value = tokens.slice(1).join(" "); }
    }
  }
  if (connectors.has(token(value.split(" ")[0] ?? ""))) value = value.slice(value.indexOf(" ") + 1);
  else if (value !== original) value = stripElision(value);
  if (!Number.isFinite(quantity) || quantity <= 0 || quantity > 1e9) { quantity = null; unit = null; }
  const name = value.split(/[;]|,(?!\d)/)[0].replace(/\s*\([^()]*\)\s*$/, "").trim().slice(0, 120);
  return name ? { name, quantity, unit, original, note: original === name ? null : original.slice(0, 200) } : null;
}

const factors = { GRAM: 1, KILOGRAM: 1000, MILLILITRE: 1, LITRE: 1000 };
function inUnit(item, unit) {
  if (item.quantity == null || !unit) return null;
  if (item.unit === unit) return Number(item.quantity);
  if (!factors[item.unit] || !factors[unit] || item.unit.endsWith("GRAM") !== unit.endsWith("GRAM")) return null;
  return Number(item.quantity) * factors[item.unit] / factors[unit];
}

export function shortfall(wanted, listed) {
  const total = inUnit(wanted, listed.unit);
  if (total == null || listed.quantity == null) return null;
  let quantity = total - Number(listed.quantity), unit = listed.unit;
  if (quantity < 0.001 && (unit === "KILOGRAM" || unit === "LITRE")) {
    quantity *= 1000;
    unit = unit === "KILOGRAM" ? "GRAM" : "MILLILITRE";
  }
  return quantity > 0.0005 && Number.isFinite(quantity) ? { quantity, unit } : null;
}

export function combineIngredient(first, next) {
  const amount = inUnit(next, first.unit);
  if (first.quantity != null && amount != null) first.quantity = Number(first.quantity) + amount;
  else { first.quantity = null; first.unit = null; }
  const notes = [first.note, next.note].filter(Boolean).flatMap(note => note.split("; "));
  first.original += "; " + next.original;
  const originals = first.quantity == null ? first.original.split("; ") : [];
  const extras = new Set(notes);
  for (const original of originals) extras.delete(original);
  first.note = [...originals, ...extras].join("; ").slice(0, 8000) || null;
}

// A plain-text share should also be readable by the Markdown importer.
export function sharedLine(item, details, locale, t) {
  const quantity = item.quantity == null ? "" : new Intl.NumberFormat(locale, {
    useGrouping: false, maximumFractionDigits: 15,
  }).format(Number(item.quantity)) + " " + t(item.unit) + " ";
  const more = details ? [item.store, item.note].filter(Boolean).join(" · ") : "";
  return ((item.checked ? "☑ " : "☐ ") + quantity + item.name + (more ? " (" + more + ")" : "")).replace(/[\r\n\u2028\u2029]+/g, " ");
}
