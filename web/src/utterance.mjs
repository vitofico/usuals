// The app's rule-based capture parser (LocalUtteranceParser in :core:parse), driven by the same input-language packs.
import { words, pairs, unitWords, measured, decimal, ungroup, amountReader, leadingFraction, stripElision, isChiliProduct } from "./import.mjs";

const TOKEN_EDGE = ".,;:!?¡¿\"'`()[]{}";
const NAME_EDGE = ".,;:!?¡¿\"'`()[]{}*·•_/\\|-";
const GLUED = /^(\d+(?:[.,]\d+)?)([a-zñ]+)$/u, TIMES = /^(?:[x×](\d+)|(\d+)[x×])$/;
const LONGEST_AMOUNT = 6; // "two hundred and fifty five" and a half word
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

/** foldToken with one kind of apostrophe, kept where a word is elided: "dell'". */
const plain = (word) => { const straight = word.replace(/’/g, "'"); return foldToken(straight) + (straight.endsWith("'") && straight.length > 1 ? "'" : ""); };

/** Returns `(utterance) => [{ name, quantity, unit, note }]`. It never throws and never yields a blank name. */
export function utteranceParser(packs) {
  const set = (key) => new Set(words(packs, key));
  const { amountAt, unitHalf, insideAmount } = amountReader(packs);
  const multipliers = new Map([...pairs(packs, "multipliers")].map(([k, v]) => [k, Number(v)]));
  const units = unitWords(packs), noise = set("noise"), connectors = set("connectors"), articles = set("articles");
  const conjunctions = set("conjunctions"), measures = new Set(words(packs, "recipe-measures").map(foldToken));
  const measureWords = Math.max(0, ...[...measures].map((measure) => measure.split(" ").length));
  const phrases = words(packs, "phrases").map((phrase) => phrase.split(" ").map(foldToken)).sort((a, b) => b.length - a.length);
  const startsWith = (tokens, at, phrase) => phrase.every((word, i) => tokens[at + i] === word);
  const phraseWords = (key) => words(packs, key).map((phrase) => phrase.split(" ").map((word) => plain(word))).sort((a, b) => b.length - a.length);
  const partitives = phraseWords("partitives"), closings = phraseWords("closing-noise");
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
  /** Whether the conjunction between start and end belongs to an amount, as in "un litro y medio". */
  function joinsAmount(text, start, from, end) {
    const split = (part) => part.split(/\s+/).filter(Boolean).map(quantityToken), before = split(text.slice(start, from));
    return before.length > 0 && insideAmount([...before, foldToken(text.slice(from, end).trim()), ...split(/^[^,;\r\n]*/.exec(text.slice(end))[0])], before.length);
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
      if (join && (insidePhrase(text, start, i, i + join[0].length) || joinsAmount(text, start, i, i + join[0].length))) join = null;
      if (ch === ";" || ch === "," && !decimal || ch === "\n" || ch === "\r" || join) {
        result.push(text.slice(start, i)); i += join ? join[0].length - 1 : 0; start = i + 1; inNote = false;
      }
    }
    result.push(text.slice(start)); return result;
  }

  const quantityToken = word => foldToken(word.replace(/^\.(?=\d)/, "0."));
  const glued = (token) => {
    const match = GLUED.exec(token), amount = match && decimal(match[1]), unit = match && units.get(match[2]);
    return amount > 0 && unit ? inUnits(amount, unit, 1) : null;
  };
  /** `half` is what "and a half" behind these tokens adds: half a kilo, or six of a dozen. */
  const taken = (amount, unit, consumed, half = 0) => ({ quantity: { amount, unit }, consumed, half });
  const inUnits = (amount, word, consumed) => { const total = measured(amount, word); return taken(total.amount, total.unit, consumed, measured(.5, word).amount); };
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
    const amount = amountAt(folded);
    if (!amount) return 0;
    const start = amount.used + (articles.has(folded[amount.used]) ? 1 : 0);
    for (let length = Math.min(measureWords, folded.length - start); length > 0; length--)
      if (measures.has(folded.slice(start, start + length).join(" "))) return start + length;
    return 0;
  }

  function leadingQuantity(folded) {
    const read = folded.length ? leadingAmount(folded) : null, more = read?.half ? unitHalf(folded, read.consumed) : 0;
    return more ? taken(read.quantity.amount + read.half, read.quantity.unit, read.consumed + more) : read;
  }

  function leadingAmount(folded) {
    const first = glued(folded[0]);
    if (first) return first;
    const times = timesCount(folded[0], folded[1]);
    if (times) return times;
    const read = amountAt(folded), amount = read?.amount;
    // "2 % milk" names the milk, not two of it.
    let cursor = read?.used ?? 0;
    if (read && folded[cursor]?.startsWith("%")) return null;
    if (amount == null && !multipliers.has(folded[0]) && !units.has(folded[0])) return null;
    // "half a litre": English slips an article between the number and the unit.
    if (amount != null && articles.has(folded[cursor]) && (units.has(folded[cursor + 1]) || multipliers.has(folded[cursor + 1]))) cursor++;
    if (cursor < folded.length) {
      const multiplier = multipliers.get(folded[cursor]);
      if (multiplier != null) return taken((amount ?? 1) * multiplier, "PIECE", cursor + 1, multiplier / 2);
      if (isChiliProduct(folded, cursor, connectors) && !unitHalf(folded, cursor + 1)) return amount == null ? null : taken(amount, "PIECE", cursor);
      const unit = units.get(folded[cursor]);
      if (unit) {
        if (amount == null && !connectors.has(folded[cursor + 1]) && !unitHalf(folded, cursor + 1)) return null;
        return inUnits(amount ?? 1, unit, cursor + 1);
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
    if (end) return end;
    // "leche un litro y medio": read what stands before the half, then add it.
    const more = [2, 3].find((tokens) => unitHalf(folded, folded.length - tokens) === tokens);
    if (more) {
      const read = trailingQuantity(folded.slice(0, -more));
      return read?.half ? taken(read.quantity.amount + read.half, read.quantity.unit, read.consumed + more) : null;
    }
    const unit = units.get(last), at = folded.length - 1;
    for (let start = unit ? Math.max(0, at - LONGEST_AMOUNT) : at; start < at; start++) {
      const read = amountAt(folded, start);
      if (read?.used === at - start) return inUnits(read.amount, unit, read.used + 1);
    }
    return null;
  }

  /** "please" and "to the list" at the end of what was said, as long as something else was said too. */
  function dropClosing(text) {
    let tokens = text.split(/\s+/).filter(Boolean); const said = tokens.length;
    for (let closing; closing = closings.find((phrase) => tokens.length > phrase.length && startsWith(tokens.map(plain), tokens.length - phrase.length, phrase));)
      tokens = tokens.slice(0, -closing.length);
    return tokens.length < said ? tokens.join(" ") : text.trim();
  }

  /** "du lait", "un po' di pane" and "a few eggs" name the thing and no amount. An elided article is part of a word: "dell'olio". */
  function dropPartitive(tokens) {
    const keys = tokens.map(plain);
    for (const phrase of partitives) {
      const last = phrase.length - 1, elided = phrase[last].endsWith("'");
      if (!phrase.every((word, i) => i === last && elided ? keys[i]?.startsWith(word) && keys[i].length > word.length : keys[i] === word)) continue;
      if (elided) return [tokens[last].slice(tokens[last].search(/['’]/) + 1), ...tokens.slice(last + 1)];
      if (tokens.length > phrase.length) return tokens.slice(phrase.length);
    }
    return tokens;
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
    text = dropClosing(main);
    // A trailing "for ..." keeps its marker: the note reads back as a phrase.
    for (const marker of noteMarkers) {
      const index = marker.exec(text)?.index ?? -1;
      if (index <= 0 || !text.slice(0, index).trim()) continue;
      notes.push(text.slice(index).trim());
      text = dropClosing(text.slice(0, index));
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
    const fixedAt = (keys) => keys.findIndex((_, i) => phrases.some((phrase) => startsWith(keys, i, phrase)));
    if (fixedAt(tokens.map(foldToken)) !== 0) tokens = dropPartitive(tokens);
    const keys = tokens.map(foldToken);
    const at = fixedAt(keys);
    const fixedName = at < 0 ? [] : tokens.slice(at), phrase = at < 0 ? [] : phrases.find((words) => startsWith(keys, at, words));
    if (at >= 0) tokens = tokens.slice(0, at);
    const fraction = leadingFraction(tokens.join(" "), (word) => units.has(word) || measures.has(word));
    if (fraction) tokens = `${fraction.amount} ${fraction.rest}`.trim().split(" ");
    let quantity = null;
    const folded = fraction ? [tokens[0], ...tokens.slice(1).map(quantityToken)] : ungroup(tokens.map(quantityToken), units);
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
      const trailing = trailingQuantity(ungroup(tokens.slice(at < 0 ? 0 : at + phrase.length).map(quantityToken), units));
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
