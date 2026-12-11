# Baton

Phase 0 Android Kotlin starter — a clean build & CI baseline.

- App name: `Baton`
- Namespace / applicationId: `com.aaqib.baton`
- minSdk 26 · targetSdk 35 · compileSdk 35 · JVM 17
- Gradle Kotlin DSL (Gradle 8.9, AGP 8.7.3)
- CI (`.github/workflows/build.yml`) builds `assembleDebug` on every push to
  `main` and on manual dispatch, prints the APK size and SHA-256 signing
  fingerprint in the job summary, and uploads
  `Baton-v0.1.<run_number>.apk`.
- Debug and release are both signed with one persistent keystore supplied
  through GitHub Actions Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
  `KEY_ALIAS`, `KEY_PASSWORD`). CI fails if any secret is missing, so a build
  never falls back to an ephemeral runner key. No signing material is in this
  repository.
