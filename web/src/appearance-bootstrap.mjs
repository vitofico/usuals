// Loaded as a classic script so saved appearance is set before styles and the body.
(() => {
  const read = (key) => {
    try { return localStorage.getItem(key); } catch { return null; }
  };
  const palette = read("usuals-palette");
  document.documentElement.dataset.palette = palette == null ? "aubergine"
    : ["aubergine", "grove", "tide", "plum", "aegean"].includes(palette) ? palette : "plum";
  const background = read("usuals-background-style");
  document.documentElement.dataset.backgroundStyle =
    ["plain", "cut-letter"].includes(background) ? background : "artwork";
})();
