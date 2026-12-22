# Changes on 21 Dec 2026

Backend (all 79 tests pass):
- Gemini safetySettings BLOCK_NONE for chat, transcription and the phone agent (`app/ai/gemini.py`).
- New actions `open_app`, `whatsapp_message`, `phone_task` (`app/actions.py`).
- `app/assist.py`: `POST /transcribe` (base64 WAV to text with Gemini) and `POST /agent/step` (screen text to the next action).

Android (pure logic compiled and tested on a computer; the rest is checked by CI):
- `voice/SpeechFixes.kt`: respells words Kokoro would skip (capitalised contractions, possessives, names) using the voice's own lexicon file, spells out words nothing else fixes. Owner's list in Voice Lab (`PronunciationPanel`).
- `voice/WavEncoder.kt` + `access/AssistApi.kt`: hands-free sends each spoken turn to `/transcribe` (switch "Accurate listening", default on, on-device text is the fallback).
- `access/`: accessibility service, screen reader, `PhoneAgent` loop, `AppMatcher`, `AppLauncher`, `PhoneControl`, panel in Voice Lab. Actions `open_app`, `whatsapp_message` (opens wa.me chat then presses Send) and `phone_task` run in `ActionExecutor`.
- `AlfredIsland`: tap the panel to dismiss; the conversation ends.

Still to do:
- The chat microphone button still uses Google's recogniser (only hands-free uses /transcribe).
- Wake word accuracy ("Hey" heard often, "Alfred" rarely).
- Optional switch to confirm calls, texts and deletions.
- Check the first CI build of this commit; fix compile errors if any (Android code outside `access/` pure logic could not be compiled locally).
