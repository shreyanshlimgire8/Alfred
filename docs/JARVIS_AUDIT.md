# Jarvis audit and reuse plan

Source: https://github.com/judejulius/jarvis at commit `746f3a4` (8 Dec 2026). MIT licence, Copyright (c) 2026 Mohammad Joud Julius. 150 Kotlin files. Anything copied or adapted keeps the notice in `THIRD_PARTY_NOTICES.md`.

"Read" means the source was opened and understood. "Names only" means judged from file names, sizes and the README; open the file before reusing it.

## Already reused (16 to 17 Dec 2026)

| Jarvis file | What it gave Alfred | Where it landed |
|---|---|---|
| `voice/SpeechPacer.kt` (read) | Measures how fast the voice makes speech and sizes each piece to fit, first piece short | `voice/SpeechPacing.kt` (`VoiceSpeed`, `SpeechPacer`, `makePaced`) |
| `voice/SpeechChunks.kt` (read) | Cuts a reply at sentence ends, then commas, then spaces | `voice/SpeechPacing.kt` (`SpeechChunks`) |
| `voice/Kokoro.kt` (read) | Make speech on one thread, play on another; first piece at most 40 characters; model stays loaded and is freed after 10 idle minutes; the audio callback must be a real class, not a lambda (the same bug that crashed Alfred under R8) | `voice/AlfredSpeaker.kt` |

## Findings from the files read

- **Kokoro speed.** Jarvis documents the same problem Alfred has: on many phones Kokoro makes speech only about as fast as it plays. Its answer is pacing, not a faster model. Its model is `kokoro-int8-en-v0_19` (English only, 11 voices including `bm_george` and `bm_lewis`), not the multi-language v1.0 that Alfred uses. Whether v0.19 is faster on the Moto g64 is untested and worth a try.
- **Stock phrases.** Jarvis renders short replies ("Done.", "On it.", greetings) once, stores them as PCM on disk, and plays them instantly with the model unloaded. Not ported yet. Alfred's replies come from the language model, so this only helps for fixed acknowledgements.
- **Wake word (read `voice/VoiceInput.kt`, `voice/WakePhrase.kt`).** Uses sherpa-onnx `KeywordSpotter` with the 3.3M gigaspeech zipformer model (17 MB download, about 5 MB kept). Any phrase works without training: `WakePhrase.keyword` splits the phrase into the model's BPE pieces using a `wake-pieces.txt` asset and adds a boost and threshold (for example `:2.0 #0.1`). Jarvis reports 18 of 18 hits and 0 of 60 false alarms for its phrase. This makes "Hey Alfred" (task 3) possible with no model training and the same sherpa-onnx library Alfred already ships, so no second runtime is needed. A "stop" keyword is also listened for while the assistant speaks.
- **Listening.** `VoiceInput.kt` (34 KB) owns the microphone, runs the wake word and then recognises the command from the same audio stream so nothing is lost after the wake word, uses the acoustic echo canceller, and reopens a failed microphone. It uses the Kroko streaming zipformer (`sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06`, about 70 MB) for commands. Worth trying as Alfred's recogniser if the 2023 model is still not accurate enough.

## Plan for the rest (in order)

1. **Wake word "Hey Alfred"** (task 3): port `WakePhrase` and the keyword spotter setup into a small foreground service with a notification. Needs the `wake-pieces.txt` asset (extracted from the model's `bpe.model`; Jarvis ships one). Test with the phone locked.
2. **Conversation loop** (task 4): continuous turns using `AlfredSpeaker` for sentence-by-sentence speech and the echo canceller from `VoiceInput`.
3. **Offline command router** (names only: `router/FastCommandRouter.kt` 327 lines and `agent/FastCommandRouter.kt` 519 lines, two competing versions; `router/FastActionExecutor.kt` 34 KB, `router/AppMatcher.kt`, `contacts/ContactMatcher.kt`): instant commands such as flashlight, home, back, call a contact, without a round trip to the model. Alfred's actions currently go through the backend. Read both routers and keep one.
4. **Stock phrase cache** for instant acknowledgements.
5. **Phone control through the accessibility service** (names only: `accessibility/JarvisAccessibilityService.kt` 20 KB, `ScreenReader.kt`, `agent/PhoneAgent.kt` 26 KB): the part that lets the assistant use other apps. Large and sensitive; only after the voice work, and with an off switch.
6. Skip or defer: `service/JarvisService.kt` (1311 lines, too big to copy as is; take ideas only), local model runtime (`runtime/EmbeddedRuntime.kt`, `GgufDownloader.kt`), floating bubble and task island UI, routines, memory store (Alfred keeps memory in Supabase).

## Open decision

Jarvis confirms before calls, texts and deletions; Alfred runs actions with no approval by default (owner's choice). Suggested: an optional "ask before calls, texts and deletions" switch, off by default.

## Status log

- 16 Dec: crash in Alfred's voice fixed (R8 rewrote the callback lambda); exit-reason diagnostics and Crash check panel added.
- 16 Dec: recogniser changed to streaming zipformer en-2023-06-26 (310 MB download, about 73 MB kept); transcribed all of its sample recordings correctly on a computer.
- 16 Dec report from the phone: Kokoro with 2 threads ran at 1.72 times real time (8.2 s to the first sound for 4.8 s of speech), the voice model took 3.5 s to load, and the recognition model 6.2 s. Chat was still speaking with the phone's own voice.
- 17 Dec: chat now speaks with the Voice Lab voice (`AlfredSpeaker`), engines stay loaded, thread count (2, 3 or 4) is stored and applies to chat as well as Voice Lab. Not yet run on the phone.
