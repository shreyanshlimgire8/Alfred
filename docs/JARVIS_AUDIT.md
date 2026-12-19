# Jarvis audit and reuse plan

Source: https://github.com/judejulius/jarvis at commit `746f3a4` (8 Dec 2026). MIT licence, Copyright (c) 2026 Mohammad Joud Julius. 150 Kotlin files. Anything copied or adapted keeps the notice in `THIRD_PARTY_NOTICES.md`.

"Read" means the source was opened and understood. "Names only" means judged from file names, sizes and the README; open the file before reusing it.

## Already reused (16 to 19 Dec 2026)

| Jarvis file | What it gave Alfred | Where it landed |
|---|---|---|
| `voice/SpeechPacer.kt` (read) | Measures how fast the voice makes speech and sizes each piece to fit, first piece short | `voice/SpeechPacing.kt` (`VoiceSpeed`, `SpeechPacer`, `makePaced`) |
| `voice/SpeechChunks.kt` (read) | Cuts a reply at sentence ends, then commas, then spaces | `voice/SpeechPacing.kt` (`SpeechChunks`) |
| `voice/Kokoro.kt` (read) | Make speech on one thread, play on another; short first piece; model stays loaded and is freed after 10 idle minutes; the audio callback must be a real class, not a lambda (the same bug that crashed Alfred under R8) | `voice/AlfredSpeaker.kt` |
| `voice/WakePhrase.kt`, `voice/VoiceInput.kt` (read), `assets/wake-pieces.txt` | Wake word for any phrase through sherpa-onnx `KeywordSpotter`: the phrase is cut into the model's pieces by highest score, no training. Same keyword model, same spotter settings | `voice/WakeWord.kt`, `voice/WakeWordService.kt`, `assets/wake-pieces.txt` |

## Findings from the files read

- **Kokoro speed.** Jarvis documents the same problem Alfred has: on many phones Kokoro makes speech only about as fast as it plays. Its answer is pacing, not a faster model. Its model is `kokoro-int8-en-v0_19` (English only, 11 voices including `bm_george` and `bm_lewis`), not the multi-language v1.0 that Alfred uses. Whether v0.19 is faster on the Moto g64 is untested and worth a try. Piper voices do not work with the pinned sherpa-onnx 2.0.3 (its Piper phonemizer was removed), so Kokoro is the only British voice that runs.
- **Stock phrases.** Jarvis renders short replies ("Done.", "On it.", greetings) once, stores them as PCM on disk, and plays them instantly. Not ported yet. Could mask Kokoro's first-piece delay.
- **Wake word.** Jarvis reports 18 of 18 hits and 0 of 60 false alarms for its phrase. The owner's real voice did not match well on the standard spelling ("Hey" was heard, "Alfred" rarely), so Alfred also learns the owner's own pronunciation (below).
- **Listening.** `VoiceInput.kt` (34 KB) owns the microphone, runs the wake word and then recognises the command from the same audio stream so nothing is lost after the wake word, uses the acoustic echo canceller, and reopens a failed microphone. It uses the Kroko streaming zipformer (`sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06`, about 70 MB) for commands. Worth trying as Alfred's recogniser if the 2023 model is still not accurate enough.

## Plan for the rest (in order)

1. **Wake word**: built, see below. Still to do: acoustic echo cancellation, a "stop" keyword while Alfred speaks.
2. **Hands-free conversation**: built 19 Dec, see below, not yet tried on the phone.
3. **Chat uses the on-device recogniser** instead of Google's (which needs internet and is what the owner finds inaccurate). The hands-free path already uses the on-device one; the Mic button in chat does not.
4. **Offline command router** (names only: `router/FastCommandRouter.kt` 327 lines and `agent/FastCommandRouter.kt` 519 lines, two competing versions; `router/FastActionExecutor.kt` 34 KB, `router/AppMatcher.kt`, `contacts/ContactMatcher.kt`): instant commands such as flashlight, home, back, call a contact, without a round trip to the model. Read both routers and keep one.
5. **Stock phrase cache** for instant acknowledgements.
6. **Phone control through the accessibility service** (names only: `accessibility/JarvisAccessibilityService.kt` 20 KB, `ScreenReader.kt`, `agent/PhoneAgent.kt` 26 KB): would let the assistant do alarms, timers and app actions from the background without a tap. Large and sensitive; with an off switch.
7. **Local model** (owner asked about PocketPal models): the models are standard GGUF files. Jarvis has `runtime/EmbeddedRuntime.kt` and `GgufDownloader.kt` that could be adapted. Android keeps PocketPal's own files private, so Alfred downloads its own copy or the owner picks a `.gguf` file. No PocketPal local server was confirmed.
8. Skip or defer: `service/JarvisService.kt` (1311 lines, too big to copy as is), floating bubble and task island UI, routines, memory store (Alfred keeps memory in Supabase).

## Open decision

Jarvis confirms before calls, texts and deletions; Alfred runs actions with no approval by default (owner's choice). Suggested: an optional "ask before calls, texts and deletions" switch, off by default.

## Wake word as built

- Voice Lab, "Wake word": download the 17 MB keyword model, edit the phrase (one to four plain words, default "Hey Alfred"), **Teach my voice** (five recordings; the keyword model also acts as a recogniser, and the pieces it hears are added as extra keywords, which matches the owner's accent by construction; tested on a computer with different synthetic voices), sensitivity slider (default 80%), switch on, live status (running, processor use, times heard, problems), **Test the wake word now** (20 s in-app test with a level bar), shortcut to battery settings, warning if notifications are off.
- Spelling variants of "Alfred" (Elfred, Alfrid, Alford, Alphred) are added automatically.
- `WakeWordService` is a foreground microphone service with a notification (Pause or Resume, Stop). It listens only while Alfred is closed and not paused. Audio is read in 0.4 s blocks (about two processor wake-ups a second). It pauses by itself while battery saver is on or the battery is under 15% and not charging. It keeps running if Alfred is swiped away. It is not restarted by Android if killed (not allowed for a microphone service); Alfred restores it when opened.
- On the phrase: a beep, then hands-free if ready, otherwise a "Tap to talk" notification (and an attempt to open Alfred, which Android usually refuses).

## Hands-free as built (19 Dec)

- `HandsFree.kt`: after the beep the microphone opens at once while the on-device models (voice detection and the 2023 streaming recogniser) load in parallel; what was said while loading is kept and caught up on. The request goes to the same chat backend as the app (same session, continuing the last conversation if under 10 minutes old) and the answer is spoken while it streams, with the chat voice chosen in Voice Lab. Then it listens for a follow-up (5 s), up to 4 turns, and returns to the wake word.
- Alfred waits for his own speech to finish before listening again.
- Actions (alarm, timer, call, text, calendar, maps, links) cannot start from a background service on Android 15, so each becomes a "tap to do it" notification and Alfred says so. `ActionExecutor.intentFor` prepares the intent.
- Needs: Voice detection and Speech recognition downloaded (Voice Lab step 1), and being signed in. A switch in Voice Lab turns it off.
- The listening models stay loaded for 10 minutes after use (about 200 MB), then are freed.
- Not done: echo cancellation, a spoken "stop", running calls and alarms without a tap.

## Status log

- 16 Dec: crash in Alfred's voice fixed (R8 rewrote the callback lambda); exit-reason diagnostics and Crash check panel added.
- 16 Dec: recogniser changed to streaming zipformer en-2023-06-26 (310 MB download, about 73 MB kept). The owner's "Models on disk: 249 MB" shows it is installed; chat does not use it (chat uses Google's recogniser).
- 16 Dec report from the phone: Kokoro with 2 threads ran at 1.72 times real time (8.2 s to the first sound for 4.8 s of speech), the voice model took 3.5 s to load, and the recognition model 6.2 s.
- 17 Dec: chat speaks the Voice Lab voice (`AlfredSpeaker`); Jarvis pacing ported; wake word added.
- 18 Dec: chat speaks while the reply streams in (`SpeechStreamCutter`); chat voice choice (phone voice instant, default, or Alfred's voice); wake word live status, in-app test, sensitivity, battery guards; reply timing shown in Voice Lab.
- 18 Dec report from the phone: "Hey" was heard 4 to 5 times out of a test, "Alfred" once, "Hey Alfred" never; chat voice still felt delayed.
- 18 to 19 Dec: Teach my voice added; recogniser end-of-speech wait cut to about 1 s; first Kokoro piece shortened to 14 characters; hands-free conversation added. All builds green on GitHub; none of the 18 to 19 Dec work has been tried on the phone yet.
- CI now writes compile errors to the run page (short paths), readable without a login: open the failing run on github.com, and the annotation or summary lists them.
