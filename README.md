# Tidepool Home Launcher

A calm, TalkBack-friendly Android home screen: App Library first, Spotlight search, a dock, notification and Control Center buttons, original sound effects, and optional ringtone and notification tones.

- Kotlin, no third-party services, no network access, no data collection.
- Targets Android 16 (API 36), minimum Android 11 (API 30).
- Release steps: see `RELEASE_STEPS.md`. Store listing text: `store/STORE_LISTING.md`.

## Build
    export JAVA_HOME=/opt/homebrew/opt/openjdk@17
    ./gradlew assembleDebug      # debug APK
    ./gradlew bundleRelease      # needs release/keystore.properties (not in this repo)

The upload signing key lives only outside version control. Never commit it.
