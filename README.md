# TeleDrive - Aprax

Native Android cloud-drive client foundation using Kotlin, Jetpack Compose, Material 3 and Telegram TDLib.

## Current project status

This repository is the first buildable foundation: Compose dashboard/navigation, local file selection, transfer UI, Room metadata schema, encrypted-key foundation, TDLib dependency, and GitHub Actions APK publishing workflow.

**Telegram account login and channel upload are not yet implemented end-to-end.** Do not treat the current UI as connected cloud storage. The next implementation phase must wire TDLib authorization updates, obtain `api_id`/`api_hash`, create/select the private storage channel, then implement uploads/downloads and recovery tests.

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

The values are exposed through `BuildConfig`. They are application identifiers, not user login tokens. Never store OTPs, passwords or Telegram session files in GitHub.

## Build

```bash
./gradlew assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## GitHub release automation

Push to `main` or run the workflow manually. It builds and validates the debug APK, then creates a GitHub Release with the APK attached. The first successful workflow run creates the first release.

## Storage design

- Private Telegram channel: intended remote storage destination.
- TDLib: official Telegram client library; the app must use supported TDLib APIs and respect Telegram upload limits/rate limits.
- Chunking: application-level split/reassembly may be used for large files, but it does not bypass Telegram restrictions or guarantee unlimited storage.
- Room: local file/folder index and transfer state.
- Android Keystore: protect local encryption keys.
- Client-side AES-GCM: planned for file content encryption before upload.

## Important

This app is not affiliated with Telegram. Telegram API credentials and the user's Telegram session must be handled securely. The app must not upload private files without explicit user action.
