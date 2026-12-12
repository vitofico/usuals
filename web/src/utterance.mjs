// The app's rule-based capture parser (LocalUtteranceParser in :core:parse), driven by the same input-language packs.
import { words, pairs, stripElision, isChiliProduct } from "./import.mjs";

const TOKEN_EDGE = ".,;:!?¡¿\"'`()[]{}";
const NAME_EDGE = ".,;:!?¡¿\"'`()[]{}*·•_/\\|-";
const DECIMAL = /^\d+(?:[.,]\d+)?$/, GLUED = /^(\d+(?:[.,]\d+)?)([a-zñ]+)$/u, TIMES = /^[x×](\d+)$/;
const trimChars = (text, chars) => {
  let start = 0, end = text.length;
  while (start < end && chars.includes(text[start])) start++;
  while (end > start && chars.includes(text[end - 1])) end--;
  return text.slice(start, end);
};
const escape = (text) => text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

/** Kotlin's foldToken: lowercase, accents dropped except the tilde of ñ, edge punctuation trimmed. */
export function foldToken(raw) {
  let folded = "";
  for (const c of raw.toLowerCase().normalize("NFD"))
    if (c === "̃" && folded.endsWith("n")) folded += c;
    else if (!/\p{M}/u.test(c)) folded += c;
  return trimChars(folded.normalize("NFC"), TOKEN_EDGE);
}

/** Returns `(utterance) => [{ name, quantity, unit, note }]`. It never throws and never yields a blank name. */
export function utteranceParser(packs) {
  const set = (key) => new Set(words(packs, key));
  const numbers = new Map([...pairs(packs, "numbers")].map(([k, v]) => [k, Number(v)]));
  const multipliers = new Map([...pairs(packs, "multipliers")].map(([k, v]) => [k, Number(v)]));
  const units = pairs(packs, "units"), noise = set("noise"), connectors = set("connectors"), articles = set("articles");
  const conjunctions = set("conjunctions");
  const nonNames = new Set([...connectors, ...articles, ...conjunctions, ...words(packs, "non-names")]);
  const noteMarkers = [...set("note-markers")].map((marker) => new RegExp(escape(` ${marker} `), "iu"));
  const conjunction = new RegExp(String.raw`^\s+(?:` + [...conjunctions].sort().map(escape).join("|") + String.raw`)\s+`, "iu");
  function segments(text) {
    const result = []; let depth = 0, start = 0, inNote = false;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (ch === "(") depth++;
      if (ch === ")" && depth > 0) depth--;
      if (depth) continue;
      const decimal = ch === "," && /[0-9]/.test(text[i - 1] ?? "") && /[0-9]/.test(text[i + 1] ?? "");
      if (noteMarkers.some(marker => marker.exec(text.slice(i))?.index === 0)) inNote = true;
      const join = !inNote && /\s/u.test(ch) && conjunction.exec(text.slice(i));
      if (ch === ";" || ch === "," && !decimal || ch === "\n" || ch === "\r" || join) {
        result.push(text.slice(start, i)); i += join ? join[0].length - 1 : 0; start = i + 1; inNote = false;
      }
    }
    result.push(text.slice(start)); return result;
  }

  const quantityToken = word => foldToken(word.replace(/^\.(?=\d)/, "0."));
  const decimal = (token) => DECIMAL.test(token) ? Number(token.replace(",", ".")) : null;
  const numberValue = (token) => numbers.get(token) ?? decimal(token);
  const glued = (token) => {
    const match = GLUED.exec(token), amount = match && decimal(match[1]), unit = match && units.get(match[2]);
    return amount != null && unit ? { amount, unit } : null;
  };
  const taken = (amount, unit, consumed) => ({ quantity: { amount, unit }, consumed });

  function leadingQuantity(folded) {
    if (!folded.length) return null;
    const first = glued(folded[0]);
    if (first) return taken(first.amount, first.unit, 1);
    const amount = numberValue(folded[0]);
    let cursor = amount != null ? 1 : 0;
    if (amount == null && !multipliers.has(folded[0]) && !units.has(folded[0])) return null;
    // "half a litre": English slips an article between the number and the unit.
    if (amount != null && articles.has(folded[cursor]) && (units.has(folded[cursor + 1]) || multipliers.has(folded[cursor + 1]))) cursor++;
    if (cursor < folded.length) {
      const multiplier = multipliers.get(folded[cursor]);
      if (multiplier != null) return taken((amount ?? 1) * multiplier, "PIECE", cursor + 1);
      if (isChiliProduct(folded, cursor, connectors)) return amount == null ? null : taken(amount, "PIECE", cursor);
      const unit = units.get(folded[cursor]);
      if (unit) {
        if (amount == null && !connectors.has(folded[cursor + 1])) return null;
        return taken(amount ?? 1, unit, cursor + 1);
      }
    }
    return amount == null ? null : taken(amount, "PIECE", cursor);
  }

  function trailingQuantity(folded) {
    const last = folded.at(-1);
    if (last == null) return null;
    const times = TIMES.exec(last), count = times && Number.parseInt(times[1], 10);
    if (count > 0 && count <= 2147483647) return taken(count, "PIECE", 1);
    const end = glued(last);
    if (end) return taken(end.amount, end.unit, 1);
    const unit = units.get(last), amount = folded.length >= 2 ? numberValue(folded.at(-2)) : null;
    return unit && amount != null ? taken(amount, unit, 2) : null;
  }

  function segment(raw) {
    const notes = [];
    let text = raw.trim();
    let main = "", parenthetical = "", depth = 0;
    for (const ch of text) {
      if (ch === "(") { if (depth++ > 0) parenthetical += ch; }
      else if (ch === ")" && depth > 0) { if (--depth === 0) { notes.push(parenthetical.trim()); parenthetical = ""; main += " "; } else parenthetical += ch; }
      else if (depth > 0) parenthetical += ch;
      else main += ch;
    }
    if (parenthetical) notes.push(parenthetical.trim());
    text = main.trim();
    // A trailing "for ..." keeps its marker: the note reads back as a phrase.
    for (const marker of noteMarkers) {
      const index = marker.exec(text)?.index ?? -1;
      if (index <= 0 || !text.slice(0, index).trim()) continue;
      notes.push(text.slice(index).trim());
      text = text.slice(0, index).trim();
      break;
    }
    let tokens = text.split(/\s+/).filter((word) => word.trim());
    let skip = 0;
    while (skip < tokens.length) {
      const key = foldToken(tokens[skip]);
      if (!noise.has(key) || key === "the" && !/the/i.test(tokens[skip].normalize("NFC")) ||
          key === "te" && foldToken(tokens[skip + 1] ?? "") !== "plait") break;
      skip++;
    }
    tokens = tokens.slice(skip);
    if (!tokens.length) return null;
    let quantity = null;
    const leading = leadingQuantity(tokens.map(quantityToken));
    if (leading) {
      quantity = leading.quantity;
      tokens = tokens.slice(leading.consumed);
      if (tokens.length && connectors.has(foldToken(tokens[0]))) tokens = tokens.slice(1);
      else if (tokens.length) tokens[0] = stripElision(tokens[0]);
    } else {
      const trailing = trailingQuantity(tokens.map(quantityToken));
      if (trailing && tokens.length > trailing.consumed) {
        quantity = trailing.quantity;
        tokens = tokens.slice(0, -trailing.consumed);
      }
    }
    const name = trimChars(tokens.join(" ").trim(), NAME_EDGE).trim();
    if (!name || !/\p{L}/u.test(name) || name.split(/\s+/).every((word) => nonNames.has(foldToken(word)))) return null;
    const note = notes.filter((n) => n.trim()).join(", ");
    return { name, quantity: quantity?.amount ?? null, unit: quantity?.unit ?? null, note: note || null };
  }

  return (utterance, rejected = []) => {
    if (typeof utterance !== "string" || !utterance.trim()) return [];
    return segments(utterance).map(raw => {
      const item = segment(raw);
      if (!item && /[\p{L}\p{N}]/u.test(raw)) rejected.push(raw.trim());
      return item;
    }).filter(Boolean);
  };
}
