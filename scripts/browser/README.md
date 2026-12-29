# Isolated browser journeys

`journeys.mjs` serves the production `web/` assets on a temporary loopback port
and intercepts account/list calls with synthetic responses. It never uses an
existing browser profile, account, deployment or provider. The synthetic intent
handler is a UI fixture, not a substitute for server reducer/protocol tests.

The browser CI job runs Chromium with Playwright 1.62.1 and axe-core 4.11.0.
It requires scans at both widths and retains synthetic reports and screenshots
for three days. To run locally, use a
host-installed Playwright module and its matching Chromium or WebKit:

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
keyboard focus, two synthetic accounts in separate browser contexts, real file
selection and production modules. It covers delayed
checks, partial Save retry, live updates, 200 shops with 25 purchases each,
import rejection, a lost upload-batch response, navigation, startup recovery and
phone-offer expiry. Reports contain node counts, search wall time, script errors
and WCAG A/AA axe findings on partial Save, rejected import, expired phone
offer, light list and German dark list screens. Nonzero findings fail the run. Screenshots include desktop 200% zoom.

`pages.mjs` runs first, in Chromium's desktop size. It holds back or refuses single
answers to cover the start screen, page titles and history, typing during live
updates, queued and failed saves, leaving with unsent ticks, a reload in shopping
mode, and focus in lists, aisles, favourites, Account, People and sharing.

These bounded synthetic journeys do not establish production latency, screen
reader behavior, camera support, contrast of every theme or all browser versions.
Keep native Android, server protocol and human visual/accessibility checks.

# Real browser and Android convergence

`cross-client.mjs` pairs with
`io.theficos.usuals.CrossClientSyncDeviceTest` on a **fresh disposable debug
emulator**. It uses the real production browser modules, server and Android
service/repository ports. It does not intercept requests. Its native half refuses
an existing connection, pending grant or nonempty debug shopping data.

The coordinator builds and installs both debug APKs through `scripts/dgradle`,
then starts `server/scripts/preview-local` in a separate terminal. Wait for its
private `ready.json`. Run the host orchestration with that exact newly created
directory and an explicit emulator serial:

```sh
USUALS_PREVIEW_DIRECTORY="$PWD/server/build/browser-preview.XXXXXX" \
USUALS_DISPOSABLE_EMULATOR=1 ADB_SERIAL=emulator-5554 \
PLAYWRIGHT_MODULE=/absolute/path/to/playwright/index.mjs \
node scripts/browser/cross-client.mjs
```

The script verifies the fixture's private file permissions, synthetic-ready
marker and loopback origin. It checks the device is an emulator, sets up
`adb reverse` for the preview port and starts only the opt-in debug test. The
operator remains responsible for creating a disposable emulator and preserving
other local instances; the script never clears or uninstalls an app.

Alice and Bob sign in through the browser. Bob creates a one-use connection
offer using the shipped browser protocol modules, and sends it privately to the
native test. The runner compares visible row state and stable row/purchase IDs
after browser add/edit, native add/check, both clients' finish/undo cycles,
offline native capture plus an online browser write, reconnection, and removal
of Bob's shared-list membership. Every bridge command is written atomically into
the debug app's private files. Generated passwords and the offer fragment never
enter arguments, reports or console output.

The final JSON report lives in a new private `server/build/cross-client.*`
directory. Only bounded stage/error names are printed on failure, because raw
Playwright diagnostics can include typed credentials. The native test signs out
its synthetic grant on completion; the host removes its reverse mapping. Stop
the preview using its documented private `stop` file and dispose of the emulator
when finished. This host script performs ADB actions only when explicitly run;
it does not build APKs or invoke Gradle.


## Optional device jobs

Include the marker in a same-repository PR description **before pushing**
to select a fresh hosted Android 13 AVD. Each job uses its own runner.

| Marker | Checks |
| --- | --- |
| `[device-qa]` | Paired debug APKs, synthetic timings, filtered Finish shop with concurrent edits, accessibility at normal and large font sizes and the paired journey. Only the stage markers and bounded timing measures are uploaded as device evidence. |
| `[optimized-qa]` | Clean unsigned optimized builds of the PR base and candidate. The job signs both with one disposable debug identity, adds and checks an item offline on the base, installs the candidate over it and verifies restart, Finish and Undo. The two unsigned digests appear in the job log. No test-signed APK or key is uploaded. |

The optimized journey expects the default English setup and the base version's
guided tour. When changing their labels, account for both versions in
`optimized-upgrade.py`. Neither job runs against a user installation. Physical
TalkBack, optical barcode recognition and widget resize checks remain separate.
