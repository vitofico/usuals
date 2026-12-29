# Capture parity contract

Android `CaptureParityTest` and browser `utterance.test.mjs` consume the same
`core/parse/src/test/resources/capture-parity.tsv` corpus. It covers English,
Spanish, Italian, French and German quantities, notes, nested and incomplete
parentheses, compact separators and decimal commas. Each expected row includes
its normalized identity, quantity, unit and note. Both suites are part of the
existing Android and browser release gates. Extend this corpus whenever common
capture grammar changes. Ingredient-line mode deliberately treats preparation
commas as notes; ordinary capture treats top-level commas as item separators.
Normalization rules remain version 1; this change corrects segmentation only.
Amounts may be several number words, a thousands group ("1.000 g") or carry a
half behind the unit. A group stays a decimal in front of kilograms and litres,
where scales print three decimals.

# Autocomplete evaluation

Run `scripts/dgradle :smart:autocompleteReplay -Phistory=/path/to/local-export.json`
against an explicitly selected local shopping export. The report compares the
current purchase-row frequency with distinct-shop frequency using only earlier
shops for each held-out shop. Prefixes use the first two normalized characters.
Top-five hits, first-choice hits and estimated characters saved are proxies;
exports do not contain observed suggestion acceptance or actual typing. Output
contains aggregate counts only. Ranking remains unchanged. Evaluate real local
history, including duplicate-heavy imports, before considering a rollout.
