# Question Finder AI

Native Android starter app for keeping PDFs and searching their selectable text.

## First-build features
- Add one or more PDFs using Android's document picker.
- Keep the PDF list between app launches.
- Delete PDFs from the library.
- Search selectable PDF text for keywords and text-based equations.
- GitHub Actions builds a debug APK and uploads it as an artifact.

## Current limitations
- Search is text-based. Scanned PDFs, diagrams, and image-only questions are not recognized yet.
- Results show matching text excerpts, not exact page navigation.
- This is an initial MVP, not a finished production release.

## Build
With JDK 17 and Gradle 8.9, run gradle assembleDebug.
APK output: app/build/outputs/apk/debug/app-debug.apk.

GitHub Actions runs on pushes to main and can also be started manually from the Actions tab.
