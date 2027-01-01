# Privacy

Usuals works offline without an account. It contains no advertising, analytics,
crash reporting or Google Play Services. This policy covers the Android app,
optional self-hosted Usuals server and its browser client.

## On your Android device

Lists, purchase history, aliases and preferences are stored locally. Shopping
exports use readable JSON by default at the location you choose. The export
preview shows list and receipt-photo counts and personal preferences. You can
exclude receipt photos or choose a passphrase-protected ZIP using AES-256.
Keep its passphrase separately: Usuals cannot recover it. Import reports a wrong
passphrase without replacing your existing shopping data. Account credentials,
model credentials, sharing membership and product caches are excluded.
Android cloud backup is excluded; device transfer also excludes model
credentials and the account connection. Model credentials and the account
connection use Android Keystore-backed protection.

Camera access is requested for scanning and optional list-photo capture and microphone access for voice capture.
Barcode decoding runs on the device. Voice uses your selected Android speech
service, preferring on-device recognition when available. That service may send
audio to its provider; Usuals cannot attest its processing. Keyboard entry works
without microphone access. Optional shopping reminders use local notifications.

If you enable alerts for items added to shared lists, Android notifications can
show item names. Usuals asks Android to hide these notifications on the lock
screen. You can turn off item alerts in **Settings > Notifications**.

## Requests you choose

- Product lookup is off by default. Enabling Open Food Facts lookup sends the
  scanned barcode directly to Open Food Facts. When Open Food Facts answers that
  the barcode is not food, the same barcode is also sent to the sister database
  it names (Open Beauty Facts, Open Products Facts or Open Pet Food Facts, run by
  the same organisation) for a product name. Your IP address is visible to
  those services. Product data is cached locally and its source is credited.
  List rows show grades and allergen flags only from that local cache and never
  request anything. The allergens you choose to flag stay on that phone: they are
  never synced, shared, exported or included in a backup or device transfer.
- Sharing a recipe URL fetches that page directly from your device. The website
  sees the URL and connection metadata. Structured recipe parsing is local.
- Model assistance is optional and disabled by default. An explicit model action
  sends recipe text or a prepared photo and any configured API credential to your
  selected service. Image compatibility checks use synthetic pixels. Source photos are decoded locally, resized and re-encoded without source
  metadata. Selection and preview alone send no photo. Markdown parsing is local.
  Its operator's policies apply. A local endpoint label does not prove encryption
  or an absence of server-side storage.

Product lookups and recipe downloads go directly from the client to those sites.
With server AI enabled, explicit model inputs go through your selected Usuals
server to its displayed provider. That server can read these submissions and
handles provider credentials. Personal provider keys saved there are encrypted
with a separately managed server wrapping key. They do not enter shopping
exports or your lists. Provider changes require renewed confirmation.
The gateway does not persist inputs, photos or outputs. The server operator and
provider control their infrastructure and retention policies. In direct native
mode, the model key stays in Android Keystore and requests go directly to its
configured endpoint.

### Reading a photo

Selecting, capturing or previewing a photo does not submit it. Review the
destination before choosing **Read photo**. A synthetic image may first be sent
to check compatibility. Review suggested items before adding them.

- **Server AI on Android or in the browser.** Your Usuals server receives the
  prepared photo and forwards it to the selected provider. A personal provider
  key saved in account settings is stored encrypted on your Usuals server. The
  compatibility check can use a separate request from the photo itself.
- **Direct Android provider.** The phone sends the prepared photo directly to
  your configured provider. The app can reuse a recent successful compatibility
  check for the same configuration.
- **Legacy direct browser import.** Only this browser route requires a provider
  origin approved for direct access. The browser sends the prepared photo to
  that provider without account cookies. It keeps the direct connection key and
  image in memory for the dialog and clears them when it closes.

### Personal shopping choices

Pantry overrides and optional repeat details stay on this device. Shopping
rows explicitly created from those settings follow the selected list's normal
sync.

## Optional account and sharing

Signed-out lists stay on the phone unless you share or export them. When
connecting a phone, review the account, server and lists before you approve
[the first upload](docs/server-connection.md#review-the-first-upload). Approving
uploads your lists and history, including archived lists. New lists also sync
while signed in. Receipt photos stay on the phone. The server applies every
change, so it can read your lists, and so can whoever runs it.
Choose a server you trust, run by you or by someone you know.

The server encrypts stored lists with a key kept outside the database. That
protects a copied database or backup; it does not protect against the running
server or its operator. Operators control their own retention, backups and
server access. The server also sees request timing, sizes and connection
metadata.

When you share a list, everyone you add can read and edit it and add others.
Open **Share** in the browser to see the server's
[directory setting](server/README.md#choose-account-visibility-before-inviting-people).

- **Trusted household** (the default) lets eligible accounts find each other by
  name and email address across the server.
- **Private community** limits search to accounts already sharing a list with
  you. Email invitations may still be available. Requiring an invitation to
  register does not itself restrict search.

In either mode, existing list members can see each other's names and the
owner's email address. Removing someone or leaving stops access. The app
removes its copy on the next sync. This cannot recall copies already made.

Signing out tries to send pending changes first. Signing out anyway loses
unsent changes. Signing out removes rejected edits, staged restore data,
account lists and local receipt photos from the phone. Export photos you
want to keep beforehand. Synced lists remain on the server. Deleting a list
you own removes it for everyone who has it.

Web accounts use an operator-configured SSO provider or standalone local
credentials. Account identity, sessions and connected phones are stored by that
operator. The browser reads lists from the server. It can keep personal shopping
choices locally, including favourite product names and quantities, aisle order,
muted or paused suggestions, occasion packs and recovery copies. Signing out
leaves those choices on this browser. Before signing out on a shared computer,
open **Preferences > Forget shopping choices on this browser** to clear this
account’s choices and recovery copies. Lists on the server stay intact.
Shopping mode, the chosen store and which items were already shown are
remembered only until you sign out or close the tab.

Browsers trust code delivered by their server. A server that changes that code
can see whatever the page shows. The browser asks for the
camera only for **Use camera** in photo import and never uses the microphone.

## Control and reporting

Disable optional services in Settings. Export shopping data before deleting app
storage or changing devices. Disconnect a phone from **Account > Connected phones**
in the web app. Ask your chosen server operator about account removal, stored
lists and backup retention. This repository does not operate a paid hosting
service.

Report security issues using the [security policy](SECURITY.md).
See the [security model](docs/security-model.md) for the trust boundaries.
