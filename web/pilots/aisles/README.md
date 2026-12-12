# Aisle trials

This directory stays outside the server package. It uses synthetic data and keeps all changes in the open page. From the repository root run `python3 -m http.server 8765 --bind 127.0.0.1 --directory web` and open [the pilot](http://127.0.0.1:8765/pilots/aisles/). Run the isolated model checks with `node --test web/pilots/aisles/model.test.mjs`.

## Route setup

Expand the order preview for three consistent single-store trips. Change a category with the arrows and check that the list order stays unchanged until acceptance. Toggle inconsistent history to see the suggestion withheld. Reset restores the default layout. Compare the number of moves and setup time to a manually configured route in a moderated trial. Use a separate stopwatch for setup. Require fewer manual ordering actions before considering rollout.

## One-handed checking

Run the same twenty-item script with and without thumb controls in counterbalanced order, once per hand. Start a new trial for each run. The timer begins with the first check or pass and shows elapsed time at each action. Record the value immediately at completion. Have a moderator independently count wrong-row checks. To exercise a concurrent reorder, hold Check and activate the reorder button with a second pointer before releasing. The originally displayed item must be checked. The model tests cover reordering and removal during touch.

Keep the pilot unshipped unless median wrong-row taps fall without an increase in completion time. No account, location, persistent storage, model or external service is involved.
