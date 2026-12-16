# Question Finder AI

Native Android app for keeping PDF study material and finding questions by typed text or scanned images.

## Features
- Import one or multiple PDFs and copy them into the app's private storage.
- Keep saved PDFs across app launches; rename or delete them manually.
- Scan multiple question pages with Google ML Kit Document Scanner.
- Search selectable PDF text and OCR-rendered PDF pages.
- Return compact matches with the question number (when detected) and the actual PDF page number.
- Rank matches using token coverage, precision, and OCR-tolerant character similarity.
- GitHub Actions builds a debug APK and uploads it as an artifact.

## Notes
- OCR and question-number detection depend on scan quality and the source PDF's layout. Handwritten text, unusual numbering, columns, and complex mathematical notation may still require manual checking.
- The app searches all saved PDFs locally on the device. Imported PDFs remain until the user deletes them or clears app data/uninstalls the app.

## Build
With JDK 17 and Gradle 8.9, run:

```bash
gradle --no-daemon assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions runs on pushes to main and pull requests targeting main.
