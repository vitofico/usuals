## What and why

<!-- One to three sentences. What changes, and what problem it solves. Link the
     issue if there is one. -->

## Checklist

- [ ] I ran `scripts/check-ci` through Docker or the [checks for each affected surface](../docs/development.md) and recorded the results below.
- [ ] For UI changes, I included emulator evidence. See [device and browser checks](../scripts/browser/README.md) for the optional hosted device run.
- [ ] Tests cover the change, and they are deterministic: no wall clock, no
      locale assumptions, no hash-map ordering
- [ ] No telemetry, analytics, crash reporting or third-party SDK added
- [ ] No Google Play Services dependency added, directly or transitively
      (this is what keeps the F-Droid build possible, see the one-way doors in
      the design)
- [ ] The invariants in [`AGENTS.md`](../AGENTS.md) still hold, or this PR adds
      an ADR under `docs/decisions/` that supersedes the one it changes
- [ ] UI text has English defaults and complete translations in the affected
      [Android resources and browser catalogs](../docs/translating.md).
- [ ] No AI attribution anywhere: not in the commits, not in this PR body, not
      in a code comment

## Related issues

<!-- Closes #N, refs #M. -->
