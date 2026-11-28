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
- The home connection indicator reflects TDLib's live `updateConnectionState`; it
  never shows "Connected" unless TDLib is actually connected and authorized.

## Requirements

- Android Studio or GitHub Actions
- JDK 17
- Telegram API credentials from https://my.telegram.org

## Configure Telegram credentials

For local builds, add these to `local.properties` (never commit this file):

```properties
TELEGRAM_API_ID=123456
TELEGRAM_API_HASH=your_api_hash
```

GitHub Actions reads repository secrets:
- `TELEGRAM_API_ID`
- `TELEGRAM_API_HASH`

`app/build.gradle.kts` resolves each value from (in order): a Gradle command-line
property (`-PTELEGRAM_API_ID=...`), `local.properties`, then the environment. The
values are exposed through `BuildConfig`. They are application identifiers, not user
login tokens. Never commit `local.properties`, OTPs, passwords or Telegram session
files.

If the credentials are missing the app still builds; it reports
"Telegram API credentials are missing" instead of attempting a login.

## Build

```bash
./gradlew assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## GitHub release automation

Push to `main` or run the workflow manually. It builds and validates the debug APK,
then creates a GitHub Release with the APK attached.

A green build proves the code compiles; it does **not** prove the Telegram login
works. That requires real API credentials (secrets above) and a real account.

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
