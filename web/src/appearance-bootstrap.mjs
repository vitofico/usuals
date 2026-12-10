// Loaded as a classic script so saved appearance is set before styles and the body.
(() => {
  const read = (key) => {
    try { return localStorage.getItem(key); } catch { return null; }
  };
  const palette = read("usuals-palette");
  document.documentElement.dataset.palette = palette == null ? "aubergine"
    : ["aubergine", "grove", "tide", "plum"].includes(palette) ? palette : "plum";
  document.documentElement.dataset.backgroundStyle =
    read("usuals-background-style") === "plain" ? "plain" : "artwork";
})();
