import { defaultOrder, suggestedOrder, sampleShops, Sweep, bindTarget } from "./model.mjs";

const controls = "intro routeTitle mixedLabel yes no apply reset sweepLabel restart check pass undo reorder up down done moves".split(" ");
const copy = {
  en: "Local trial · 20 sample items · Nothing saved|Preview aisle order|Use inconsistent history|Three matching shops. Edit before applying.|No consistent route yet.|Use order|Reset order|Thumb controls|New trial|Check|Pass|Undo|Simulate a reorder|Earlier|Later|All picked up|Moves",
  it: "Prova locale · 20 articoli di esempio · Nessun salvataggio|Anteprima del percorso|Usa uno storico incoerente|Tre spese concordano. Modifica prima di applicare.|Nessun percorso coerente.|Usa ordine|Ripristina|Comandi in basso|Nuova prova|Spunta|Salta|Annulla|Simula riordino|Prima|Dopo|Tutto preso|Spostamenti",
  es: "Prueba local · 20 artículos de ejemplo · No se guarda nada|Vista previa del recorrido|Usar historial irregular|Tres compras coinciden. Ajusta el orden antes de aplicarlo.|Sin recorrido estable.|Usar orden|Restablecer|Controles inferiores|Nueva prueba|Marcar|Pasar|Deshacer|Simular cambio de orden|Antes|Después|Todo recogido|Movimientos",
  fr: "Essai local · 20 articles fictifs · Aucun enregistrement|Aperçu du parcours|Utiliser un historique variable|Trois achats concordent. Ajustez avant de valider.|Aucun parcours stable.|Appliquer|Réinitialiser|Commandes en bas|Nouvel essai|Cocher|Passer|Annuler|Simuler un changement de rang|Avant|Après|Tout est pris|Déplacements",
  de: "Lokaler Test · 20 Beispiele · Keine Speicherung|Reihenfolge ansehen|Unregelmäßigen Verlauf verwenden|Drei Einkäufe stimmen überein. Vor dem Anwenden anpassen.|Keine einheitliche Route.|Übernehmen|Zurücksetzen|Daumensteuerung|Neuer Test|Abhaken|Weiter|Zurück|Umsortierung simulieren|Früher|Später|Alles eingepackt|Schritte",
};
const goods = {
  en: "Produce,Apples,Pears,Carrots,Tomatoes,Lemons|Dairy,Milk,Butter,Yogurt,Cream,Cheese|Bakery,Bread,Rolls,Pita,Bagels,Baguette|Pantry,Rice,Pasta,Tea,Beans,Coffee",
  it: "Ortofrutta,Mele,Pere,Carote,Pomodori,Limoni|Latticini,Latte,Burro,Yogurt,Panna,Formaggio|Pane,Pane,Panini,Pita,Bagel,Baguette|Dispensa,Riso,Pasta,Tè,Fagioli,Caffè",
  es: "Fruta y verdura,Manzanas,Peras,Zanahorias,Tomates,Limones|Lácteos,Leche,Mantequilla,Yogur,Nata,Queso|Panadería,Pan,Panecillos,Pita,Bagels,Baguette|Despensa,Arroz,Pasta,Té,Alubias,Café",
  fr: "Fruits et légumes,Pommes,Poires,Carottes,Tomates,Citrons|Crèmerie,Lait,Beurre,Yaourt,Crème,Fromage|Boulangerie,Pain,Petits pains,Pita,Bagels,Baguette|Épicerie,Riz,Pâtes,Thé,Haricots,Café",
  de: "Obst und Gemüse,Äpfel,Birnen,Karotten,Tomaten,Zitronen|Milchprodukte,Milch,Butter,Joghurt,Sahne,Käse|Backwaren,Brot,Brötchen,Pita,Bagels,Baguette|Vorräte,Reis,Nudeln,Tee,Bohnen,Kaffee",
};

const $ = id => document.getElementById(id);
const node = (tag, text) => Object.assign(document.createElement(tag), { textContent: text });
const ids = order => order.flatMap(category => Array.from({ length: 5 }, (_, i) => defaultOrder.indexOf(category) * 5 + i));
let layout = defaultOrder, preview, trial, started, moves = 0, words, names, categories;
function configure() {
  const language = $("language").value;
  document.documentElement.lang = language;
  const text = copy[language].split("|");
  words = Object.fromEntries(controls.map((key, index) => [key, text[index]]));
  for (const id of controls) if ($(id)) $(id).textContent = words[id];
  const groups = goods[language].split("|").map(group => group.split(","));
  categories = Object.fromEntries(defaultOrder.map((category, i) => [category, groups[i][0]]));
  names = groups.flatMap(group => group.slice(1));
  proposal();
  draw();
}
function proposal() {
  $("evidence").textContent = preview ? words.yes : words.no;
  $("apply").disabled = !preview;
  $("preview").replaceChildren(...(preview ?? []).map((category, i) => {
    const row = node("div", "");
    row.className = "order";
    row.append(node("span", categories[category]));
    for (const offset of [-1, 1]) {
      const button = node("button", offset === 1 ? "↓" : "↑");
      button.setAttribute("aria-label", categories[category] + " · " + (offset === 1 ? words.down : words.up));
      const j = i + offset;
      button.disabled = !preview[j];
      button.onclick = () => {
        [preview[i], preview[j]] = [preview[j], preview[i]];
        moves++;
        proposal();
        progress();
        $("preview").children[j].querySelector("button:enabled").focus();
      };
      row.append(button);
    }
    return row;
  }));
}
function learn() {
  preview = suggestedOrder("Market A", sampleShops($("mixed").checked));
  moves = 0;
  proposal();
  progress();
}
function progress() {
  const elapsed = started === null ? 0 : (performance.now() - started) / 1000;
  $("progress").textContent = trial.checked.size + " / 20 · " + elapsed.toFixed(1) + " s · " + words.moves + " " + moves;
}
function draw() {
  const container = $("list");
  container.replaceChildren();
  for (const key of layout) {
    container.append(node("h2", categories[key]));
    for (const id of trial.ids.filter(i => defaultOrder[Math.floor(i / 5)] === key)) {
      const checked = trial.checked.has(id);
      const button = node("button", (checked ? "✓  " : "○  ") + names[id]);
      button.setAttribute("aria-pressed", checked);
      button.id = "item" + id;
      button.onclick = () => {
        if (checked) {
          trial.checked.delete(id);
          trial.history = [];
          draw();
        } else act("check", id);
        $(button.id).focus({ preventScroll: true });
      };
      container.append(button);
    }
  }
  document.querySelector("footer").hidden = !$("sweep").checked;
  const next = trial.target;
  $("next").textContent = next === undefined ? words.done :
    categories[defaultOrder[Math.floor(next / 5)]] + " · " + names[next];
  $("pass").disabled = $("check").disabled = next === undefined;
  $("undo").disabled = !trial.history.length;
  progress();
}
function act(action, id) {
  if (!trial.act(action, id)) return;
  started ??= performance.now();
  draw();
}
function restart() {
  trial = new Sweep(ids(layout));
  started = null;
  draw();
}
$("mixed").onchange = learn;
$("language").onchange = configure;
$("apply").onclick = () => { layout = [...preview]; trial.ids = ids(layout); draw(); };
$("reset").onclick = () => { layout = defaultOrder; trial.ids = ids(layout); learn(); draw(); };
$("restart").onclick = restart;
$("sweep").onchange = draw;
$("undo").onclick = () => { trial.undo(); draw(); };
$("reorder").onclick = () => {
  trial.ids = layout.flatMap(key => trial.ids.filter(id => defaultOrder[Math.floor(id / 5)] === key).reverse());
  draw();
};
for (const action of ["check", "pass"]) bindTarget($(action), () => trial.target, id => act(action, id));
trial = new Sweep(ids(layout));
started = null;
preview = suggestedOrder("Market A", sampleShops(false));
configure();
