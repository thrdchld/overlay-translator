# Screen Story

## Setup
1. Choose an installed Android text-to-speech engine.
2. Choose Indonesian or English as the TTS language.
3. Choose one reading mode and set text size.
4. Grant overlay and screen-capture permissions when prompted.
5. For Novel Auto Page, enable the Screen Story gesture service under Android Accessibility settings.

## Modes
- **Select Area:** tap the floating Aa bubble, drag a rectangle around the text, and release to OCR that region.
- **Full Screen:** tap Aa to OCR the visible app content while excluding system bars.
- **Novel Auto Page:** tap Aa to OCR and speak the visible page. When speech finishes, Screen Story sends a left-swipe gesture, waits for the page transition, and reads again. Stop the session from the floating panel or persistent notification.

The Accessibility service only dispatches gestures and does not retrieve window content. Automatic page turning depends on the target reader supporting left-swipe navigation. Readers that use vertical scrolling or a different page-turn gesture may not work with this mode.

## Floating controls
- Area / Full / Auto switch the active reading mode.
- A− / A+ change text size.
- Copy copies extracted text.
- Baca reads the current extracted text.
- Jeda stops speech and disables automatic page turning.
- Berikutnya requests the next page in auto mode.
- Tutup panel dismisses the text panel but leaves the Aa bubble active.
- Stop ends the capture session and removes all overlays.

OCR uses on-device ML Kit Latin recognition. Indonesian and English are recognized independently of the selected TTS language. No screen content is uploaded by the app.
