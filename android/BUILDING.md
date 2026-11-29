# Building AS Music 4 for Android

GitHub builds the app on every push that touches `android/`
(workflow: `.github/workflows/android.yml`). Download the APK from
**Actions → Build Android APK → latest run → Artifacts → AS-Music-android-APK**
(it downloads as a .zip; the APK is inside).

## A new app beside the old one

The GitHub build is **AS Music 4** (`com.ahmedsoliman.asmusic4`). It installs
next to the old AS Music 3.9 (`com.ahmedsoliman.asmusic`) instead of replacing
it, so the old app and its downloaded songs stay untouched. AS Music 4 starts
with an empty library.

Each build gets `versionCode = 100 + run number`, so a newer build always
installs as an update of the previous AS Music 4 and keeps its songs.

## Signing

No setup needed. Builds are signed with `app/ci-signing.keystore`, a key made
for this repo and committed on purpose so every build is signed the same way.

Optional: to use a private key instead, add these repository secrets
(**Settings → Secrets and variables → Actions**): `ANDROID_KEYSTORE_BASE64`
(`base64 -w0 your.jks`), `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`. Do this **before** installing AS Music 4, or be ready to
reinstall it once: Android refuses an update signed with a different key.

Local builds can use a `keystore.properties` file next to `settings.gradle.kts`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).
