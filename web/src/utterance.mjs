// The app's rule-based capture parser (LocalUtteranceParser in :core:parse), driven by the same input-language packs.
import { words, pairs, unitWords, measured, leadingFraction, stripElision, isChiliProduct } from "./import.mjs";

const TOKEN_EDGE = ".,;:!?¡¿\"'`()[]{}";
const NAME_EDGE = ".,;:!?¡¿\"'`()[]{}*·•_/\\|-";
const DECIMAL = /^\d+(?:[.,]\d+)?$/, GLUED = /^(\d+(?:[.,]\d+)?)([a-zñ]+)$/u, TIMES = /^(?:[x×](\d+)|(\d+)[x×])$/;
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
  const units = unitWords(packs), noise = set("noise"), connectors = set("connectors"), articles = set("articles");
  const conjunctions = set("conjunctions"), measures = new Set(words(packs, "recipe-measures").map(foldToken));
  const measureWords = Math.max(0, ...[...measures].map((measure) => measure.split(" ").length));
  const phrases = words(packs, "phrases").map((phrase) => phrase.split(" ").map(foldToken)).sort((a, b) => b.length - a.length);
  const startsWith = (tokens, at, phrase) => phrase.every((word, i) => tokens[at + i] === word);
  const nonNames = new Set([...connectors, ...articles, ...conjunctions, ...words(packs, "non-names")]);
  const noteMarkers = [...set("note-markers")].map((marker) => new RegExp(escape(` ${marker} `), "iu"));
  const conjunction = new RegExp(String.raw`^\s+(?:` + [...conjunctions].sort().map(escape).join("|") + String.raw`)\s+`, "iu");
  /** Whether the conjunction between start and end belongs to a fixed product name, as in "mac and cheese". */
  function insidePhrase(text, start, from, end) {
    if (!phrases.length) return false;
    const split = (part) => part.split(/[\s,;]+/).filter(Boolean), longest = phrases[0].length;
    const before = split(text.slice(start, from)).slice(-longest), after = split(text.slice(end)).slice(0, longest);
    const tokens = [...before, text.slice(from, end).trim(), ...after].map(foldToken);
    return phrases.some((phrase) => phrase.some((_, back) => startsWith(tokens, before.length - back, phrase)));
  }
  function segments(text) {
    const result = []; let depth = 0, start = 0, inNote = false;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (ch === "(") depth++;
      if (ch === ")" && depth > 0) depth--;
      if (depth) continue;
      const decimal = ch === "," && /[0-9]/.test(text[i - 1] ?? "") && /[0-9]/.test(text[i + 1] ?? "");
      if (noteMarkers.some(marker => marker.exec(text.slice(i))?.index === 0)) inNote = true;
      let join = !inNote && /\s/u.test(ch) && conjunction.exec(text.slice(i));
      if (join && insidePhrase(text, start, i, i + join[0].length)) join = null;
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
    return amount != null && unit ? measured(amount, unit) : null;
  };
  const taken = (amount, unit, consumed) => ({ quantity: { amount, unit }, consumed });
  /** "2x", "x2", "2 x" or "x 2", as a count and the tokens it took. */
  function timesCount(first, second) {
    const match = TIMES.exec(first), mark = (token) => token === "x" || token === "×";
    const digits = match ? match[1] ?? match[2] : mark(first) ? second : mark(second) ? first : null;
    const count = /^\d+$/.test(digits ?? "") ? Number(digits) : 0;
    return count > 0 && count <= 2147483647 ? taken(count, "PIECE", match ? 1 : 2) : null;
  }
  /** Leading tokens that hold an amount in a measure the app does not convert: "2 lb", "8oz", "half a pound"; 0 for none. */
  function leadingMeasure(folded) {
    if (!folded.length) return 0;
    const match = GLUED.exec(folded[0]);
    if (match) return measures.has(match[2]) ? 1 : 0;
    if (numberValue(folded[0]) == null) return 0;
    const start = articles.has(folded[1]) ? 2 : 1;
    for (let length = Math.min(measureWords, folded.length - start); length > 0; length--)
      if (measures.has(folded.slice(start, start + length).join(" "))) return start + length;
    return 0;
  }

  function leadingQuantity(folded) {
    if (!folded.length) return null;
    const first = glued(folded[0]);
    if (first) return taken(first.amount, first.unit, 1);
    const times = timesCount(folded[0], folded[1]);
    if (times) return times;
    const amount = numberValue(folded[0]);
    // "2 % milk" names the milk, not two of it.
    if (amount != null && folded[1]?.startsWith("%")) return null;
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
        const total = measured(amount ?? 1, unit);
        return taken(total.amount, total.unit, cursor + 1);
      }
    }
    return amount == null ? null : taken(amount, "PIECE", cursor);
  }

  function trailingQuantity(folded) {
    const last = folded.at(-1);
    if (last == null) return null;
    const times = timesCount(last) ?? (folded.length >= 2 ? timesCount(folded.at(-2), last) : null);
    // Behind a name only the last tokens count, so "x2 l" does not end in "x2".
    if (times && (times.consumed === 2 || TIMES.test(last))) return times;
    const end = glued(last);
    if (end) return taken(end.amount, end.unit, 1);
    const unit = units.get(last), amount = folded.length >= 2 ? numberValue(folded.at(-2)) : null;
    if (!unit || amount == null) return null;
    const total = measured(amount, unit);
    return taken(total.amount, total.unit, 2);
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
    // A fixed product name stays whole: only what stands around it is read as a quantity.
    const keys = tokens.map(foldToken);
    const at = keys.findIndex((_, i) => phrases.some((phrase) => startsWith(keys, i, phrase)));
    const fixedName = at < 0 ? [] : tokens.slice(at), phrase = at < 0 ? [] : phrases.find((words) => startsWith(keys, at, words));
    if (at >= 0) tokens = tokens.slice(0, at);
    const fraction = leadingFraction(tokens.join(" "), (word) => units.has(word) || measures.has(word));
    if (fraction) tokens = `${fraction.amount} ${fraction.rest}`.trim().split(" ");
    let quantity = null;
    const folded = tokens.map(quantityToken);
    let measure = leadingMeasure(folded);
    if (measure >= tokens.length + fixedName.length) measure = 0;
    const leading = measure ? null : leadingQuantity(folded);
    if (measure || leading) {
      if (measure) notes.unshift([fraction?.written ?? tokens[0], ...tokens.slice(1, measure)].join(" "));
      quantity = leading?.quantity ?? null;
      tokens = tokens.slice(leading?.consumed ?? measure);
      if (tokens.length && connectors.has(foldToken(tokens[0]))) tokens = tokens.slice(1);
      else if (tokens.length) tokens[0] = stripElision(tokens[0]);
      tokens = [...tokens, ...fixedName];
    } else {
      tokens = [...tokens, ...fixedName];
      const trailing = trailingQuantity(tokens.slice(at < 0 ? 0 : at + phrase.length).map(quantityToken));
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
