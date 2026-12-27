# Novel Screen Reader

A lightweight Android screen reader for novels displayed in other apps.

- Configure the Indonesian or English system reading voice before starting a session.
- Set the reader text size before opening the floating reader.
- Floating Aa button captures the currently visible page.
- On-device ML Kit Latin OCR extracts Indonesian and English text.
- Extracted text appears in a scrollable overlay with font-size, copy, and text-to-speech controls.
- Use **Next page** to hide the text panel, scroll the novel, and tap Aa to capture the next page.
- Use **Close panel** to dismiss only the text panel while keeping the reader active.
- Use **End session**, **Stop reader** in the notification, or **Stop reader completely** in the app to stop screen capture and remove the floating button.
- No LLM, translation API, cloud service, account, or API key.
- Screen images are processed locally and are not uploaded by this app.

The selected TTS voice is used for the whole passage. OCR recognizes Indonesian and English text with the same on-device Latin model; the voice setting does not restrict OCR language.

Minimum Android version: Android 8.0 (API 26). The app requires overlay permission and user approval for each MediaProjection session. Apps that block screenshots with FLAG_SECURE cannot be read.

GitHub Actions builds the debug APK with JDK 17 and Gradle 8.10.2. License: Apache-2.0; see LICENSE and NOTICE.

## Continuous integration

The `Android CI` workflow builds and lints the debug APK on pushes and pull requests targeting `main`. It also supports manual runs from the GitHub Actions page.
To run the build manually, open **Actions**, select **Android CI**, choose **Run workflow**, and run it against `main`.
