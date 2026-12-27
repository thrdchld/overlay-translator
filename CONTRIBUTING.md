# Contributing

Thank you for contributing to Screen Story.

## Project scope

This project is a lightweight Android reader overlay. It extracts visible Indonesian and English text with on-device OCR and reads it with Android system text-to-speech.

Keep changes aligned with these goals:
- No generative AI, cloud OCR, translation service, account, or API key.
- No network access in the application.
- Support Android 8.0 (API 26) and newer.
- Keep technical documentation in English; user-facing setup and reading controls may use Indonesian.

## Development requirements

- JDK 17
- Android SDK 35
- Gradle 8.10.2

Run the project checks:

```bash
./gradlew assembleDebug lint
```

GitHub Actions runs the same checks and uploads a debug APK artifact.

## Change guidelines

Keep changes focused. Explain user-visible behavior changes and update the README when requirements or behavior change. Do not commit generated build outputs, local SDK configuration, credentials, or private data.
