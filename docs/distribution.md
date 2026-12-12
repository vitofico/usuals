# Android distribution

Usuals requires Android 8.0 (API 26) or newer. The production package is
`io.theficos.usuals`. Debug builds use `io.theficos.usuals.debug` and have
independent data. Keep existing installations and their data when testing
a release. Follow the [transfer guide](transfer.md) to move shopping data
from a debug preview. Connect your new phone separately for shared lists.

## Install and update

Download `app-release.apk`, `app-release.apk.sha256` and `release-identity.json`
from the same [GitHub release](https://github.com/vitofico/usuals/releases).
In the download folder on Linux, run

```sh
sha256sum -c app-release.apk.sha256
```

On macOS, use `shasum -a 256 -c app-release.apk.sha256`. Expect
`app-release.apk: OK`. A mismatch means the file differs from the checksum.
Stop and download the matching files again.

The checksum identifies the file bytes. For a separate signer check, use
`apksigner verify --print-certs app-release.apk` with Android SDK Build Tools.
Compare the SHA-256 certificate digest with the
[public signing identity](../scripts/release-certificate-sha256.txt) and
`signingCertificateSha256` in `release-identity.json`. The record also gives
the APK digest under `apk.sha256`, the version and the source commit.
If verification fails or the signer changes, stop and check the release
with the maintainer. Keep your existing installation and shopping data.

[Obtainium](https://obtainium.imranr.dev/) follows this GitHub repository directly.
Add `https://github.com/vitofico/usuals` or use the
[import configuration](../distribution/obtainium.json) and
[app link](../distribution/obtainium-link.txt). Only stable `app-release.apk`
assets are selected. There is no separate Obtainium store submission.

F-Droid [closed the initial submission on 2026-10-19](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/53283),
citing the requirement for more than three months of maintenance, failure to
follow its merge request template, and insufficient unique features. The
maintainer has paused resubmission because Usuals does not meet the maintenance
requirement. Passing the build pipeline does not establish inclusion eligibility.
Any future submission must also address the template and distinctiveness feedback;
reaching the maintenance threshold alone does not guarantee acceptance.

[Local feedback corrections and a template-based draft](../distribution/fdroid/README.md)
are prepared without posting to GitLab. The conservative earliest reconsideration
is **2027-01-20**, based on the public release on 2026-10-19, with continued
maintenance and a fresh policy/release review. Nothing submits automatically.
The overall policy and future pipeline checkboxes remain unchecked.

Usuals is not listed on F-Droid. The prepared
[metadata](../distribution/fdroid/metadata/io.theficos.usuals.yml) is retained for
future consideration. It pins the release’s full source hash, exact version, Java 21/SDK 34 build,
upstream APK and allowed signing certificate. The recipe requests signature
preservation through reproducible builds. Optional proprietary model services
are declared as `NonFreeNet`; offline lists and local models need none.

Store descriptions, screenshots and version-code changelogs live in
`fastlane/metadata/android/`. All five interface languages are represented.
New store locales add complete files there. Normal Android UI localization
continues to use only complete `values-xx/` resources.

## Automatic GitHub releases

Every push to `main` runs Android builds, tests, lint, alignment, packaged
notice checks, release-tool tests, PostgreSQL, browser protocol tests and
synthetic Chromium journeys. Changes confined to guides or unshipped
experiments under `web/pilots/` run CI without creating a new APK. Packaged
resources, application, server, browser runtime, distribution and build inputs
qualify for publication even in a mixed change.

CI uses the run's UTC creation time for both clean unsigned builds. Each
runner prepares the same local version commit on the exact source SHA.
Only `gradle.properties` and per-locale version-code changelogs change.
The name is `YYYY.MM.DD.N` with the next daily run number. The Android
code is the greater of the highest previous code plus one and `yyMMdd * 100 + 1`.
A backward date or exhausted code stops publication.

| Situation | Inputs and action |
| --- | --- |
| New candidate | Two isolated jobs build the unsigned candidate and reproduction in parallel with the full gate. Each uploads a commit-named artifact and reports its digest. After the gates pass, publication recreates the same commit, checks the artifacts, signs offline, checks native alignment and copies the signature onto the independent rebuild to require identical bytes. |
| Main advanced before publication | A stale plan or failed fast-forward due to newer main triggers fresh CI for current main. No force push or rebase is performed. |
| Retry with published version refs | A source trailer, parent, metadata diff and matching tag identify the previous version. An existing APK is downloaded and verified. If missing, recovery builds a clean candidate, signs it and builds again to check reproduction. |
| Manual recovery | Dispatch `release-apk` on main with the existing reachable tag. A missing APK requires tests and lint, then the recovery builds. An existing APK is verified in place. |

Publication checks package, version, certificate and notices against the
tagged source. It pushes the verified version commit and tag atomically.
The three public files above are immutable. Retrying compares existing
files before repairing any missing ones. The workflow token prevents bot
commits from triggering recursive releases. Obtainium follows stable releases.

Each store locale supplies `changelogs/template.txt` with 1 to 500 characters.
CI copies it to the next version-code filename. Change these templates for
localized release highlights, and keep detailed changes in `CHANGELOG.md` and
commit descriptions. Adding a store locale means adding complete files, including
its template. Keep the paused F-Droid recipe pinned to its existing release;
Android publication does not submit or update an inclusion request.

### Recovery and local verification

Before the refs are pushed, rerun `android-ci` to recreate the plan from its
original timestamp if the source is still current. Rerun all jobs if unsigned
artifacts expired. After a successful push, a rerun reuses the tagged version. To repair a tagged
release independently, dispatch `release-apk` from `main` with its existing
`vYYYY.MM.DD.N` tag. The tag must be reachable from `main`. Manual recovery runs
its own Docker tests and lint before building a missing APK; an existing signed
APK is downloaded and verified rather than rebuilt or replaced. Dispatch
`android-ci` on `main` to retry the current source after a stale or cancelled run.
The workflow needs repository contents and Actions write permissions to publish
and dispatch that fresh check. Fork pull requests receive no signing secrets or
release permissions.

For local release verification, keep the production key outside the checkout.
`scripts/sign-release /absolute/private/signing-directory` uses an offline,
read-only container without repository or Gradle-cache mounts. Its private
inputs are `usuals-release.keystore`, `keystore-password.txt`, `key-password.txt`,
`key-alias.txt` and `certificate-sha256.txt`. The certificate must match the
committed Usuals pin. Never replace a published key.

Preserve a separately clean signed candidate outside `app/build`, then repeat
the clean release-only build with no build cache. Use
`scripts/check-apk-reproducibility SIGNED_APK UNSIGNED_APK` to require exact bytes.
Restore the candidate to `app/build/outputs/apk/release/app-release.apk` and run
`scripts/verify-release TAG` against its clean, committed tag. On Linux, restore
Docker output ownership with `sudo chown -R "$(id -u):$(id -g)" app/build` before
signing or restoring the candidate. The verified three assets can be published
with `scripts/publish-release.py`, which never replaces existing bytes.

CI requires all four `USUALS_RELEASE_*` secrets: `KEYSTORE_B64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. Missing credentials fail
publication. They are decoded only after compilation and removed immediately
after isolated signing, including on failure. Encrypted offline recovery of the
key is an operator responsibility; private material never belongs in Git.

Making a source/APK release does not deploy the server. Server-held lists need
the matching server source, migration 008 and a provisioned list key; a server
with them asks older app versions to update. Existing operators must follow the
[upgrade runbook](../docs/sync/runbook.md), back up their identity and database,
and explicitly approve their own deployment.

Sources: [Obtainium app links](https://wiki.obtainium.imranr.dev/deep_links/),
[F-Droid inclusion](https://f-droid.org/en/docs/Submitting_to_F-Droid_Quick_Start_Guide/),
[F-Droid metadata](https://f-droid.org/en/docs/All_About_Descriptions_Graphics_and_Screenshots/).
