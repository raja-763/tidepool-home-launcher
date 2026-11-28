# Getting Clear Home Launcher onto Google Play

## Back this up first
`release/upload-keystore.jks` and `release/keystore.properties` are the upload signing key and its password.
Copy both somewhere safe outside this folder, such as a password manager or an encrypted drive. Never publish them.
If you enroll in Play App Signing (the default), Google can reset a lost upload key. Without it, losing the key means
you can never update the app.

## Build the release file again
    export JAVA_HOME=/opt/homebrew/opt/openjdk@17
    ./gradlew bundleRelease
Output: `app/build/outputs/bundle/release/app-release.aab`. Raise `versionCode` in `app/build.gradle.kts` for every new upload.

## Steps only you can do
1. Create a developer account at https://play.google.com/console (one-time $25 fee and identity check).
2. Host `store/privacy-policy.html` at a public web address (for example GitHub Pages), after adding your contact email.
3. Create the app in Play Console: name, language, free, Personalization category.
4. Complete the forms using `store/STORE_LISTING.md` (data safety, content rating, app access, ads: none).
5. Upload `store/icon-512.png`, `store/feature-graphic-1024x500.png` and at least two phone screenshots.
6. Create a closed test, upload `app-release.aab`, and recruit about 12 testers for 14 days (needed for new personal accounts).
7. Apply for production access, then publish.

## Decisions to make before publishing
- The package name `com.personal.clearhome` is permanent after the first upload. Change it now if you prefer another.
- The name "Clear Home" may already be taken. Check in Play Console.
- Test on more than one phone, and with and without TalkBack, before a public release.
