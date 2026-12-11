import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { runInNewContext } from "node:vm";
import { palettes, paletteId, readPalette, writePalette, backgroundStyles, backgroundStyleId, readBackgroundStyle, writeBackgroundStyle, readCompactMode, writeCompactMode } from "../src/appearance.mjs";

test("preferences round trip independently and tolerate unavailable storage", () => {
  const values = new Map();
  const storage = { getItem: (key) => values.get(key), setItem: (key, value) => values.set(key, value) };
  const blocked = { getItem() { throw Error("blocked"); }, setItem() { throw Error("full"); } };
  for (const [read, write, initial, choices] of [
    [readPalette, writePalette, "aubergine", palettes],
    [readCompactMode, writeCompactMode, false, [true, false]],
    [readBackgroundStyle, writeBackgroundStyle, "artwork", ["plain", "artwork", "cut-letter"]],
  ]) {
    assert.equal(read(storage), initial);
    for (const choice of choices) {
      const written = write(choice, storage);
      if (write !== writeCompactMode) assert.equal(written, choice);
      assert.equal(read(storage), choice);
    }
    for (const unavailable of [null, blocked]) {
      assert.equal(read(unavailable), initial);
      assert.doesNotThrow(() => {
        const written = write(choices[0], unavailable);
        if (write !== writeCompactMode) assert.equal(written, choices[0]);
      });
    }
  }
  assert.equal(writePalette("tide", null), "tide");
  assert.equal(writePalette("grove", blocked), "grove");
  writeCompactMode(true, storage);
  writeBackgroundStyle("plain", storage);
  writePalette("grove", storage);
  assert.deepEqual([readCompactMode(storage), readBackgroundStyle(storage), readPalette(storage)], [true, "plain", "grove"]);
  writeBackgroundStyle("artwork", storage);
  assert.equal(readPalette(storage), "grove");
  for (const unknown of ["future", "__proto__", {}, "GROVE"]) {
    assert.equal(paletteId(unknown), "plum");
    assert.equal(backgroundStyleId(unknown), "artwork");
  }
  writePalette("future", storage);
  assert.equal(readPalette(storage), "plum");
  assert.equal(paletteId(null), "aubergine");
  assert.equal(backgroundStyleId(null), "artwork");
});

test("saved Plum remains selected and can be restored without changing the background", () => {
  assert.deepEqual(palettes, ["aubergine", "plum", "grove", "tide"]);
  const saved = new Map([["usuals-palette", "plum"], ["usuals-background-style", "plain"]]);
  const storage = { getItem: (key) => saved.get(key), setItem: (key, value) => saved.set(key, value) };
  assert.equal(readPalette(storage), "plum");
  assert.equal(writePalette("tide", storage), "tide");
  assert.equal(writePalette("plum", storage), "plum");
  assert.equal(readPalette(storage), "plum");
  assert.equal(saved.get("usuals-palette"), "plum");
  assert.equal(readBackgroundStyle(storage), "plain");
});

test("the blocking script applies the same saved appearance as the main module", async () => {
  const bootstrap = await readFile(new URL("../src/appearance-bootstrap.mjs", import.meta.url), "utf8");
  const html = await readFile(new URL("../index.html", import.meta.url), "utf8");
  const script = '<script src="/src/appearance-bootstrap.mjs"></script>';
  assert.ok(html.includes(script) && html.indexOf(script) < html.indexOf('rel="stylesheet"'));
  const storages = [
    { getItem() { throw Error("unavailable"); } },
    ...[null, ...palettes, "future"].flatMap((palette) =>
      [null, ...backgroundStyles, "future"].map((background) => ({
        getItem: (key) => key === "usuals-palette" ? palette : background,
      }))),
  ];
  for (const storage of storages) {
    const dataset = {};
    runInNewContext(bootstrap, { document: { documentElement: { dataset } }, localStorage: storage });
    assert.deepEqual(dataset, { palette: readPalette(storage), backgroundStyle: readBackgroundStyle(storage) });
  }
});

const css = await readFile(new URL("../assets/theme.css", import.meta.url), "utf8");
const artworkCss = await readFile(new URL("../assets/collage.css", import.meta.url), "utf8");
const ambientOpacity = Math.max(...[...artworkCss.matchAll(/^\s*\.(?:ambient|list-heading)-collage\s*\{([^}]+)\}/gm)]
  .flatMap((m) => [...m[1].matchAll(/opacity:\s*([\d.]+)/g)].map((v) => Number(v[1]))));
assert.ok(ambientOpacity > 0 && ambientOpacity <= 1);
const printOpacity = Number(artworkCss.match(/\[data-background-style="cut-letter"\] \.ambient-collage \{[^}]*opacity:\s*([\d.]+)/)[1]);
const printPigments = [...artworkCss.matchAll(/--print-(?:plum|rose|overlap):\s*(#[a-f0-9]{6})/g)].map((match) => match[1]);
assert.equal(printPigments.length, 6);
const darkStart = css.indexOf("@media (prefers-color-scheme: dark)");
assert.ok(darkStart > 0);
const blocks = (text) => [...text.matchAll(/:root(?:\[data-palette="(\w+)"\])?\s*\{([^}]+)\}/g)]
  .map((m) => [m[1] ?? "aubergine", Object.fromEntries([...m[2].matchAll(/(--[\w-]+):\s*(#[a-f0-9]{6})\s*;/gi)].map((v) => [v[1], v[2]]))]);
const light = blocks(css.slice(0, darkStart)), dark = blocks(css.slice(darkStart));
function luminance(hex) {
  const rgb = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map((v) => v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
  return rgb[0] * 0.2126 + rgb[1] * 0.7152 + rgb[2] * 0.0722;
}
function contrast(a, b) {
  const x = luminance(a), y = luminance(b);
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
}
for (const palette of palettes) for (const night of [false, true]) {
  test(`${palette}/${night ? "dark" : "light"} preserves text and control contrast`, () => {
    const paletteValues = (blocks) => blocks.filter(([id]) => id === palette).map(([, values]) => values);
    const values = Object.assign({}, light[0][1], ...(night ? [dark[0][1]] : []),
      ...paletteValues(light), ...(night ? paletteValues(dark) : []));
    for (const [foreground, background] of [["ink", "paper"], ["muted", "paper"], ["muted", "ground"], ["primary", "ground"],
      ["on-action", "primary"], ["gold", "champagne"], ["muted", "mauve"], ["ink", "mauve"]]) {
      assert.ok(contrast(values[`--${foreground}`], values[`--${background}`]) >= 4.5,
        `${foreground}/${background}`);
    }
    assert.ok(contrast(values["--outline"], values["--paper"]) >= 3);
    assert.ok(contrast(values["--primary"], values["--paper"]) >= 3, "checked control fill");
    const rgb = (hex) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
    const blend = (a, b, amount) => a.map((v, i) => Math.round(v * (1 - amount) + b[i] * amount));
    const hex = (channels) => "#" + channels.map((v) => v.toString(16).padStart(2, "0")).join("");
    const paperLayers = [
      blend(rgb(values["--champagne"]), rgb(values["--gold"]), night ? 0.45 : 0.16),
      blend(rgb(values["--collage-tertiary"]), rgb(values["--collage-on-tertiary"]), 0.35),
      rgb(values["--paper"]), rgb(values["--primary"]),
    ];
    // Muted captions keep opaque ground backings; the title and header icons sit directly on the artwork.
    const printLayers = (night ? printPigments.slice(3) : printPigments.slice(0, 3)).map(rgb);
    for (const [layers, opacity] of [[paperLayers, ambientOpacity], [printLayers, printOpacity]]) {
      for (const layer of layers) {
        const paintedGround = hex(blend(rgb(values["--ground"]), layer, opacity));
        assert.ok(contrast(values["--ink"], paintedGround) >= 4.5, "main text over the strongest ambient layer");
        for (const icon of ["--primary", "--muted"]) {
          assert.ok(contrast(values[icon], paintedGround) >= 3, "unbacked header icons over ambient artwork");
        }
      }
    }
  });
}
