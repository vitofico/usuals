# Isolated browser journeys

`journeys.mjs` serves the production `web/` assets on a temporary loopback port
and intercepts account/list calls with synthetic responses. It never uses an
existing browser profile, account, deployment or provider. The synthetic intent
handler is a UI fixture, not a substitute for server reducer/protocol tests.

Use a host-installed Playwright module and its matching Chromium or WebKit:

```sh
PLAYWRIGHT_MODULE=/absolute/path/to/playwright/index.mjs \
AXE_MODULE=/absolute/path/to/axe-core/axe.min.js \
BROWSER_ENGINE=chromium \
node scripts/browser/journeys.mjs
```

Run again with `BROWSER_ENGINE=webkit`. If the browser cache differs from the
module's bundled revision, `BROWSER_EXECUTABLE` may point to a compatible local
browser binary or WebKit `pw_run.sh`. `BROWSER_OUTPUT` changes the default
`/tmp/usuals-browser-journeys` evidence directory. Without `AXE_MODULE`, reports
explicitly record that automated accessibility scanning did not run.

The pilot tests both 390 and 1280 px viewports with real DOM, native dialogs,
keyboard focus, real file selection and production modules. It covers delayed
checks, partial Save retry, live updates, 200 shops with 25 purchases each,
import rejection, a lost upload-batch response, navigation, startup recovery and
phone-offer expiry. Reports contain node counts, search wall time, script errors
and WCAG A/AA axe findings. Screenshots include desktop 200% zoom.

These bounded synthetic journeys do not establish production latency, screen
reader behavior, camera support, contrast of every theme or all browser versions.
Keep native Android, server protocol and human visual/accessibility checks.
