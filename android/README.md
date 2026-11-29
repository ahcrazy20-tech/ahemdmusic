# AS Music for Android

This folder is the Android app. GitHub builds it on every push that touches
`android/` (workflow: `.github/workflows/android.yml`). The APK appears under
**Actions → Build Android APK → latest run → Artifacts → AS-Music-android-APK**.

## Status

The code here is a **placeholder** that only proves the build works. The real
Android app (package `com.ahmedsoliman.asmusic`, Kotlin + Jetpack Compose +
Media3) was written in an Arena workspace and its source is not in this repo yet.

### Importing the real source

Ask the Arena agent to push its whole Android Gradle project into this
`android/` folder (replacing these files), so that `android/gradlew` and
`android/settings.gradle.kts` sit at the top of the folder. Nothing else needs
to change; the workflow just runs `./gradlew assembleDebug` (or
`assembleRelease` when a keystore is configured) inside `android/`.

## Signing (so new builds install over your current app)

Android only installs an update when it is signed with the **same key** as the
app already on the phone. The APK you have now is signed with the key Arena
created (`CN=Ahmed Soliman, O=AS Music`). To keep using it:

1. Get that keystore file (`.jks`), its password, alias and key password from Arena.
2. In GitHub: **Settings → Secrets and variables → Actions → New repository secret**, add:
   - `ANDROID_KEYSTORE_BASE64` — the keystore file, base64 encoded (`base64 -w0 release.jks`)
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`

Without these secrets the workflow builds a debug APK. A debug APK is signed
with a different key, so uninstall the current app before installing it.
