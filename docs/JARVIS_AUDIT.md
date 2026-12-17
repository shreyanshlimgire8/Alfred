# Jarvis audit and reuse plan

Source: https://github.com/judejulius/jarvis at commit `746f3a4` (8 Dec 2026). MIT licence, Copyright (c) 2026 Mohammad Joud Julius. 150 Kotlin files. Anything copied or adapted keeps the notice in `THIRD_PARTY_NOTICES.md`.

"Read" means the source was opened and understood. "Names only" means judged from file names, sizes and the README; open the file before reusing it.

## Already reused (16 to 17 Dec 2026)

| Jarvis file | What it gave Alfred | Where it landed |
|---|---|---|
| `voice/SpeechPacer.kt` (read) | Measures how fast the voice makes speech and sizes each piece to fit, first piece short | `voice/SpeechPacing.kt` (`VoiceSpeed`, `SpeechPacer`, `makePaced`) |
| `voice/SpeechChunks.kt` (read) | Cuts a reply at sentence ends, then commas, then spaces | `voice/SpeechPacing.kt` (`SpeechChunks`) |
| `voice/Kokoro.kt` (read) | Make speech on one thread, play on another; first piece at most 40 characters; model stays loaded and is freed after 10 idle minutes; the audio callback must be a real class, not a lambda (the same bug that crashed Alfred under R8) | `voice/AlfredSpeaker.kt` |
| `voice/WakePhrase.kt`, `voice/VoiceInput.kt` (read), `assets/wake-pieces.txt` | Wake word for any phrase through sherpa-onnx `KeywordSpotter`: the phrase is cut into the model's pieces by highest score, no training. Same keyword model, same spotter settings (boost 2.0, threshold 0.1) | `voice/WakeWord.kt`, `voice/WakeWordService.kt`, `assets/wake-pieces.txt` |

## Findings from the files read

- **Kokoro speed.** Jarvis documents the same problem Alfred has: on many phones Kokoro makes speech only about as fast as it plays. Its answer is pacing, not a faster model. Its model is `kokoro-int8-en-v0_19` (English only, 11 voices including `bm_george` and `bm_lewis`), not the multi-language v1.0 that Alfred uses. Whether v0.19 is faster on the Moto g64 is untested and worth a try.
- **Stock phrases.** Jarvis renders short replies ("Done.", "On it.", greetings) once, stores them as PCM on disk, and plays them instantly with the model unloaded. Not ported yet. Alfred's replies come from the language model, so this only helps for fixed acknowledgements.
- **Wake word.** Jarvis reports 18 of 18 hits and 0 of 60 false alarms for its phrase. Tested for Alfred on a computer with synthetic British voices: "Hey Alfred" and "Alfred" were detected in all four sentences that contained them; five sentences without the phrase (including "Hey Alice, add milk to the list") gave no detection. Not yet tested with a real microphone, so the threshold may need tuning.
- **Listening.** `VoiceInput.kt` (34 KB) owns the microphone, runs the wake word and then recognises the command from the same audio stream so nothing is lost after the wake word, uses the acoustic echo canceller, and reopens a failed microphone. It uses the Kroko streaming zipformer (`sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06`, about 70 MB) for commands. Worth trying as Alfred's recogniser if the 2023 model is still not accurate enough.

## Plan for the rest (in order)

1. **Wake word "Hey Alfred"**: DONE in code on 17 Dec (see below), not yet tried on the phone. Still to do: hands-free command capture after the wake word (needs the headless pipeline in item 2), echo cancellation, a "stop" keyword while Alfred speaks.
2. **Headless conversation** (task 4): after the wake word, capture the command with the on-device recogniser and voice detection (Voice Lab already does this), send it to the backend, and speak the reply with `AlfredSpeaker`, with no screen. Needs the chat client code from `AlfredViewModel` moved into something a service can use. Actions that open other apps cannot start from the background on Android 15, so they must wait for a notification tap (task 5).
3. **Offline command router** (names only: `router/FastCommandRouter.kt` 327 lines and `agent/FastCommandRouter.kt` 519 lines, two competing versions; `router/FastActionExecutor.kt` 34 KB, `router/AppMatcher.kt`, `contacts/ContactMatcher.kt`): instant commands such as flashlight, home, back, call a contact, without a round trip to the model. Alfred's actions currently go through the backend. Read both routers and keep one.
4. **Stock phrase cache** for instant acknowledgements.
5. **Phone control through the accessibility service** (names only: `accessibility/JarvisAccessibilityService.kt` 20 KB, `ScreenReader.kt`, `agent/PhoneAgent.kt` 26 KB): the part that lets the assistant use other apps. Large and sensitive; only after the voice work, and with an off switch.
6. Skip or defer: `service/JarvisService.kt` (1311 lines, too big to copy as is; take ideas only), local model runtime (`runtime/EmbeddedRuntime.kt`, `GgufDownloader.kt`), floating bubble and task island UI, routines, memory store (Alfred keeps memory in Supabase).

## Open decision

Jarvis confirms before calls, texts and deletions; Alfred runs actions with no approval by default (owner's choice). Suggested: an optional "ask before calls, texts and deletions" switch, off by default.

## Wake word as built (17 Dec)

- Voice Lab, top section "Wake word": download the 17 MB keyword model (checksummed like the others), edit the phrase (one to four plain words, default "Hey Alfred"), switch on. Asks for the microphone permission, and for notifications on Android 13 and newer.
- `WakeWordService` is a foreground service of type microphone with a notification (Pause or Resume, Stop). It listens only while Alfred is closed and not paused; while Alfred is open the Mic button is used.
- On hearing the phrase: a short beep, a high-priority "Alfred is listening, tap to talk" notification, and an attempt to open Alfred (Android 10 and newer usually refuse that from the background, so the notification tap is the dependable route). `MainActivity` starts the Mic as soon as it opens from that tap.
- The service is not restarted by Android if it is killed (starting a microphone service from the background is not allowed); Alfred restores it the next time it is opened.
- Battery use has not been measured.

## Status log

- 16 Dec: crash in Alfred's voice fixed (R8 rewrote the callback lambda); exit-reason diagnostics and Crash check panel added.
- 16 Dec: recogniser changed to streaming zipformer en-2023-06-26 (310 MB download, about 73 MB kept); transcribed all of its sample recordings correctly on a computer.
- 16 Dec report from the phone: Kokoro with 2 threads ran at 1.72 times real time (8.2 s to the first sound for 4.8 s of speech), the voice model took 3.5 s to load, and the recognition model 6.2 s. Chat was still speaking with the phone's own voice.
- 17 Dec: chat now speaks with the Voice Lab voice (`AlfredSpeaker`), engines stay loaded, thread count (2, 3 or 4) is stored and applies to chat as well as Voice Lab; Jarvis pacing ported. Build passed on GitHub; not yet run on the phone.
- 17 Dec: wake word added (see above). The build of this commit could not be checked from the sandbox because of the GitHub rate limit: check the newest Actions run first.
