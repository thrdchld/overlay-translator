# Novel Screen Reader

A lightweight Android screen reader for novels displayed in other apps.

- Floating Aa button starts a one-shot screen capture.
- On-device ML Kit Latin OCR extracts Indonesian and English text.
- Extracted text appears in a scrollable overlay with font-size and copy controls.
- Android system TTS can use Indonesian or English voices when installed.
- No LLM, translation API, cloud service, account, or API key.
- Screen images are processed locally and are not uploaded by this app.

Mixed-language passages use the selected TTS voice for the whole passage; automatic voice switching is intentionally omitted.

Minimum Android version: Android 8.0 (API 26). The app requires overlay permission and user approval for each MediaProjection session. Apps that block screenshots with FLAG_SECURE cannot be read.

GitHub Actions builds the debug APK with JDK 17 and Gradle 8.10.2. License: Apache-2.0; see LICENSE and NOTICE.

## Continuous integration

The `Android CI` workflow builds and lints the debug APK on pushes and pull requests targeting `main`. It also supports manual runs from the GitHub Actions page.
To run the build manually, open **Actions**, select **Android CI**, choose **Run workflow**, and run it against `main`.
