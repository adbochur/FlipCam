# FlipCam

Android video camera that flips between back and front cameras while recording.

**Current state: Phase 0.** The app is a probe that tests whether the phone can stream both
cameras at once. It records nothing yet. Full plan: [SPEC.md](SPEC.md).

## One-time setup

The repository must be **public**, because the app downloads updates without a login.

Add four secrets under Settings → Secrets and variables → Actions:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | the signing keystore, base64-encoded |
| `KEYSTORE_PASSWORD` | keystore password |
| `KEY_ALIAS` | key alias |
| `KEY_PASSWORD` | key password |

To make a keystore yourself:

```sh
keytool -genkeypair -keystore flipcam.jks -alias flipcam -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 flipcam.jks
```

**Back up the keystore and passwords.** If they are lost, updates stop working and the app
has to be uninstalled and installed again.

## Releasing

```sh
git tag -a v0.1.0 -m "What changed"
git push origin v0.1.0
```

Each release holds `FlipCam.apk` + `version.json` (stable channel) and `FlipCam-debug.apk` +
`version-debug.json` (debug channel, package `app.flipcam.debug`). Each app updates only from
its own file.

## Building locally

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

## Before sharing the APK widely

Google's Android developer verification began on 30 September 2026 in Brazil, Indonesia,
Singapore and Thailand and is planned to go global in 2027. Check the current rules:
<https://developer.android.com/developer-verification>
