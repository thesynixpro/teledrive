# TeleDrive - Aprax

Native Android cloud-drive client built on Kotlin, Jetpack Compose, Material 3 and
Telegram TDLib. Files are stored as documents inside a private Telegram channel.

## What works

- **Real TDLib login**: phone number → login code → Two-Step Verification password
  (only when the account requires it) → optional new-account registration. The flow
  is driven entirely by TDLib's `updateAuthorizationState`; the UI never fakes a
  state. The TDLib session database lives in `filesDir/tdlib`, so the user logs in
  once and later launches resume directly at *Ready*.
- **Logout** destroys the server-side session and wipes the local TDLib database.
- **Storage channel**: after login the app looks for a private channel named
  `TeleDrive - Aprax Storage`. It either reuses the one bound previously, offers the
  matching channels it found, or creates a new private channel **only after the user
  confirms**.
- **Upload / download** of arbitrary files with progress, per-part SHA-256 checks,
  cancel and retry. Files larger than 1.5 GB are split into parts; each part is an
  ordinary Telegram document and the ordering/hash manifest is stored in message
  captions.
- **Optional client-side encryption** (AES-256-GCM) with the key material held in the
  Android Keystore, so a file never leaves the device unencrypted when enabled.
- **Room** indexes every file and transfer, so the library and transfer list survive
  process death.
- **Google-Drive-style interface**: an always-light Material 3 theme with Google's
  blue accent and a five-tab bottom bar — *Home*, *My Drive*, *Gallery*, *Search* and
  *Settings*. *My Drive* browses folders and the breadcrumb, offers favourites and a
  restorable trash, and uses a rounded pill search bar with All / Files / Images /
  Videos filter chips; rows carry colour-coded circular file-type avatars. *Gallery*
  is a three-column, date-grouped grid of photos and videos drawn from Telegram's own
  thumbnails, and *Search* answers from the local index across nested folders.
- **Full-screen media viewer**: tapping a photo or a video opens it over the whole window
  on a black background instead of in a small dialog. A photo pinch-zooms between 1× and
  6× and pans once zoomed in; a video that is already on the device plays in place. The
  bar always says whether what is on screen is the full-quality copy or Telegram's preview,
  and only the real copy is ever handed to another app. Documents and PDFs keep the inline
  dialog.
- **Folders, favourites and a trash** in the local index: create, enter, rename and
  move folders; pin favourites to their own screen; deleting is a soft delete that
  only reaches Telegram once the trash is emptied, so anything can be restored first.
  Restoring a single file also brings back the trashed folders above it, so it never
  comes back invisible. *Delete forever* on a folder deletes the files inside it from
  the channel too — no message is left behind unreferenced by the index. At startup the
  index is swept once for rows whose folder no longer exists and they are lifted back to
  the root, so a folder removed by an older build cannot leave files unreachable.
- **In-app updates**: *Settings → App update* checks the project's GitHub Releases,
  downloads the newest APK and hands it to the system installer. The update installs
  over the current app in place — no uninstall — because every release is signed with
  the same cached keystore. The user still confirms the install in Android's prompt.
- The home connection indicator reflects TDLib's live `updateConnectionState`; it
  never shows "Connected" unless TDLib is actually connected and authorized.

## Requirements

- Android Studio or GitHub Actions
- JDK 17
- Telegram API credentials from https://my.telegram.org

## Configure Telegram credentials

There are two ways to supply them, and the app supports both at once.

### Per user, inside the app (default)

Each user enters their **own** API ID and API hash in **Settings → Telegram API
credentials**, or on the Home screen when the app starts without any credentials.
Get a free pair from https://my.telegram.org → *API development tools*.

Saved values are encrypted with **AES-256-GCM** using a key that lives in the Android
Keystore (non-exportable, bound to this install), then written to a private
`SharedPreferences` file. They are never logged, never synced, never committed, and
never leave the device except to Telegram itself. A device-stored pair always takes
precedence over the build-time default, so a user is never overridden by a shipped
build.

This is the intended production path: nothing has to be baked into the APK.

### Build-time default (optional)

For your own local builds, add these to `local.properties` (never commit this file):

```properties
TELEGRAM_API_ID=123456
TELEGRAM_API_HASH=your_api_hash
```

GitHub Actions can read repository secrets `TELEGRAM_API_ID` / `TELEGRAM_API_HASH`.
`app/build.gradle.kts` resolves each value from (in order): a Gradle command-line
property (`-PTELEGRAM_API_ID=...`), `local.properties`, then the environment, and
exposes it through `BuildConfig`.

These are *application* identifiers, not user login tokens — an api_hash shipped in an
APK can be extracted, which is exactly why the in-app flow above exists. Never commit
`local.properties`, OTPs, passwords or Telegram session files.

If neither source is populated the app still builds and starts; it asks the user for
their credentials instead of attempting a login.

## Build

```bash
./gradlew assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## GitHub release automation

Push to `main` or run the workflow manually. It builds and validates the debug APK,
then creates a GitHub Release with the APK attached.

A green build proves the code compiles; it does **not** prove the Telegram login
works. That requires a real account and working API credentials, entered in the app
or supplied at build time.

Every release is signed with a keystore that CI creates once and caches, so a newer
APK installs as an in-place update over the previous one. Because the *first* builds
predate that keystore, a device running one of them needs a single uninstall before
the first update; from then on updates are seamless.

## Website

`website/` is a plain static site — `index.html`, `styles.css`, `app.js` and an SVG
favicon — with no build step and no framework. It describes the app as it really is
(the real features, not aspirational ones) and points its download buttons at the
latest GitHub release. `app.js` upgrades those buttons to the exact APK asset and
shows the version line when the public GitHub API answers; when the API is
unavailable the buttons still work against the releases page.

Serve it locally with any static file server, for example:

```bash
cd website && python3 -m http.server 8080
```

## Storage design

- Private Telegram channel (`TeleDrive - Aprax Storage`): the remote storage
  destination.
- TDLib: official Telegram client library. The app uses supported TDLib APIs and
  respects Telegram upload limits and rate limits.
- Chunking: application-level split/reassembly for large files. It works within
  Telegram's limits and does not bypass them, so it does not provide unlimited
  storage.
- Captions: part 0 stores the file header (name, size, MIME, plaintext SHA-256,
  encryption flag, part count) under the `TDRV1H:` prefix; every part stores a tiny
  `TDRV1P:` index+hash marker. Ordering lives in the Room index. Both stay well below
  Telegram's 1024-character caption limit.
- Room: local file/folder index and transfer state.
- Android Keystore: protects local encryption keys.
- Client-side AES-256-GCM: optional file content encryption before upload.

## Important

This app is not affiliated with Telegram. Telegram API credentials and the user's
Telegram session must be handled securely. The app does not upload private files
without an explicit user action.
