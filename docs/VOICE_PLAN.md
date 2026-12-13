# Alfred voice assistant: Phase A (research and plan)

Status: **plan only, no voice code written yet.** Baseline inspected: commit `3c912c9` (the earlier baseline `db4087c` is outdated). Voice today is Android `SpeechRecognizer` plus `TextToSpeech` behind a Mic button, as the spec says.

Facts below were checked in December 2026 against project pages and Android docs. Anything marked **(measure)** is an estimate that Phase B replaces with real numbers from your phone.

## 1. Findings that change the spec

| Spec says | What I found | Decision |
|---|---|---|
| Porcupine is the primary wake word engine | Forum posts quoting an email from Picovoice say Free Tier AccessKeys stopped working on **30 June 2026** and no non-commercial tier is planned. Picovoice's own pricing page still lists a $0 plan, but its limits were not published. I could not confirm which is true. | **Do not depend on Porcupine.** Build the wake word behind an interface and start with **sherpa-onnx keyword spotting** (Apache-2.0, no account, no key, so nothing to leak from the APK). Porcupine can be added later as a second implementation if your Picovoice account turns out to work. |
| Always-on microphone service | Android 14+ requires `foregroundServiceType="microphone"` and the `FOREGROUND_SERVICE_MICROPHONE` permission. It **cannot be started from a boot receiver** (targeting API 34+) or from the background. | Start the service only when you tap Enable inside the app. After a reboot or force stop you must open Alfred once to re-enable. I can post a boot notification ("Tap to resume Hey Alfred") because a notification is allowed. |
| Voice commands trigger phone actions from the lock screen | Since Android 10 an app **cannot start an activity from the background** (a foreground service does not count). Dialer, Maps, browser and calendar are all activities. | See section 5: actions that need an activity are held or delivered by notification while the phone is locked. |
| Kokoro British male voice | Kokoro v1.0 in sherpa-onnx has four British male voices: `bm_daniel`, `bm_fable`, `bm_george`, `bm_lewis`. sherpa-onnx 2.0 **removed espeak-ng**, so British pronunciation of unusual words must be checked by ear. | You audition all four in Phase B. Fallback: sherpa-onnx can also run Piper British voices (smaller and faster). |

## 2. Architecture

```
Foreground service (microphone, notification with Pause / Stop)
  AudioCaptureManager        one AudioRecord, 16 kHz mono, echo cancel + noise suppress where available
    -> WakeWordDetector      sherpa-onnx KWS "Hey Alfred" (tiny model, always on)
    -> [after wake word] VoiceActivityDetector (Silero v5) -> SpeechRecognizer (sherpa streaming ASR)
VoiceSessionManager          one state machine: Standby, WakeWord, Listening, Processing, Speaking, Interrupted, Error
ConversationController       sends the transcript to the existing /chat stream, chunks text into sentences
SpeechSynthesizer            Kokoro int8 via sherpa-onnx, queued, cancellable, barge-in aware
ActionExecutor               existing code, plus a background-safe path (section 5)
VoiceModelManager            downloads, SHA-256 check, app-private storage, versions, delete
VoiceSettingsRepository      encrypted prefs
```

Idle: only the KWS model and mic capture run. ASR and TTS load when a conversation starts, so idle RAM and battery stay low. Backend, Gemini, Supabase, chat streaming and saved chats are untouched. Only recognised text leaves the phone; raw audio never does, and nothing is written to storage except a few seconds in memory.

## 3. Libraries, versions, licences

| Part | Choice | Licence | Notes |
|---|---|---|---|
| Runtime | **sherpa-onnx v2.0.3** (22 Nov 2026), official `sherpa-onnx-2.0.3.aar`, 50 MB, SHA-256 `4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50` | Apache-2.0 | CI downloads the pinned AAR and checks the hash. Keep only `arm64-v8a` to shrink the APK. v1.13.8 is the fallback if 2.0 breaks Kokoro. |
| Wake word | sherpa-onnx KWS, English zipformer 3.3M "gigaspeech" model, custom phrase "HEY ALFRED" written as BPE tokens (no training needed) | Apache-2.0 | Sensitivity is tuned by per-keyword boost and threshold. Expect tuning on your voice. |
| VAD | Silero VAD v5 through sherpa-onnx | MIT | One audio pipeline, no duplicate recorder. |
| Speech recognition | sherpa-onnx streaming zipformer, English (final pick after benchmarking two sizes) | Apache-2.0 | Partial and final text. |
| Speech synthesis | **Kokoro-82M v1.0, int8**, `kokoro-int8-multi-lang-v1_0` | Apache-2.0 (the bundled espeak data is GPL-3.0, which matters only if you distribute the app publicly with it bundled) | Voices: `bm_george`, `bm_fable`, `bm_daniel`, `bm_lewis`. |
| Optional wake word | Porcupine | Picovoice terms | Only if your Picovoice account still issues an AccessKey. The key is a secret; an AccessKey inside an APK can be extracted, so it would be entered by you at runtime, never committed. |

## 4. Downloads and resources

| Item | Size |
|---|---|
| Kokoro int8 bundle | about 132 MB download (114 MB model) |
| Silero VAD | about 2 MB **(measure)** |
| KWS model | a few MB **(measure)** |
| Streaming ASR | roughly 40 to 120 MB depending on the pick **(measure)** |
| **Total on first setup** | about 180 to 280 MB, stored in app-private storage, deletable in settings |
| APK growth | about 15 to 25 MB with arm64 only **(measure)** |

Expected, to be replaced with measurements: idle wake-word listening is a few percent of one CPU core and under about 100 MB RAM; during a conversation RAM rises by a few hundred MB; Kokoro latency on the Moto G64 is the main unknown, so Phase B shows time-to-first-audio and real-time factor on screen.

## 5. Android permissions and background limits

Needed: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS` (Android 13+), and the existing alarm, contacts and call permissions. Battery optimisation exemption is requested only if testing shows the service being killed.

When the phone is locked or the app is in the background:

| Action | Works hands-free? |
|---|---|
| Answers, web search | Yes |
| Phone call | Yes, through `TelecomManager.placeCall` (not an activity start) |
| Alarms, timers | Planned through Alfred's own alarm scheduling, because the Clock app intent needs an activity |
| Maps, links, calendar, text prefill | **No.** Alfred says what he found and posts a notification you tap |
| Private information (contacts, messages) read aloud | Held until unlock, by default |

All of this must be verified on your phone in Phase E. Rules I will not break: no AccessibilityService, no hidden recording, no permission workarounds, always a visible notification, immediate stop control.

## 6. Actions and approval

Your decision stands: **no approval step by default**, in voice mode as well. The only safeguard that remains is lock state, not confirmation: while locked, calls and anything that reveals private data wait for unlock (a switch in Voice Settings will turn this off). The wake word alone never performs an action; it only starts listening. Duplicate execution is already prevented (each action id runs once), and the action log still records what Android actually reported.

## 7. Phases

- **A (this document).** Needs your call on two decisions below.
- **B. Offline speech foundation:** CI fetches the pinned AAR; model manager (download, checksum, progress, mobile-data prompt, delete); a "Voice Lab" screen with ASR test, VAD test, Kokoro voice audition for the four British voices, and on-screen benchmarks (latency, real-time factor, memory) you can screenshot.
- **C. Wake word + foreground service:** KWS "Hey Alfred", notification with Pause / Resume / Stop, your lock-screen test, honest status when the service stops.
- **D. Conversation engine:** continuous turns, sentence-by-sentence synthesis from the SSE stream, barge-in with echo cancellation, spoken commands (stop listening, goodbye, repeat, speak slower, cancel).
- **E. Tasks by voice:** background-safe action path, lock rules.
- **F. Voice UI, settings, battery tuning.**

Each phase ends with a checklist of what to test on your phone. I cannot test on hardware, so nothing is called "working" until you report it.
