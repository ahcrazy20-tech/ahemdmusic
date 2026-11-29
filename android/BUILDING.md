# Building AS Music for Android

GitHub builds the app on every push that touches `android/`
(workflow: `.github/workflows/android.yml`). Download the APK from
**Actions → Build Android APK → latest run → Artifacts → AS-Music-android-APK**.

Each CI build gets `versionCode = 100 + run number`, so it is always newer than
the 3.9 build from Arena (versionCode 30) and installs as an update.

## Signing (so new builds install over the app on your phone)

Android only installs an update when it is signed with the **same key** as the
installed app. Your 3.9 APK is signed with `keystore/asmusic-release.jks`
(`CN=Ahmed Soliman, O=AS Music`), which is deliberately not in git.

Add it to GitHub once: **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | the .jks file, base64 encoded (`base64 -w0 asmusic-release.jks`) |
| `ANDROID_KEYSTORE_PASSWORD` | keystore password |
| `ANDROID_KEY_ALIAS` | key alias |
| `ANDROID_KEY_PASSWORD` | key password |

With the secrets set, CI builds a signed release APK that updates your installed
app in place and keeps your downloaded songs.

Without them CI builds a debug APK called **AS Music Dev**
(`com.ahmedsoliman.asmusic.dev`). It installs **next to** your current app
instead of replacing it, so nothing is lost. It starts with an empty library.

Local builds still work with a `keystore.properties` file next to
`settings.gradle.kts` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).
