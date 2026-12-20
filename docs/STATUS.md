# Status, 19 Dec 2026

## Licence note (read before copying more from Jarvis)
- The Jarvis code already in Alfred (speech pacing, wake phrase pieces, `assets/wake-pieces.txt`) comes from the **MIT** snapshot `746f3a4`. See `THIRD_PARTY_NOTICES.md`.
- The newest Jarvis (`7c06c99`, 9 Dec 2026) is **GNU GPL v3**. No code was copied from it. Its flow was studied and Alfred's own versions were written: microphone gain (`MicGain.kt`), the live overlay (`AlfredIsland.kt`), the audio kept from before the wake word, and one-breath commands (`HandsFree.kt`, `WakeStrip.kt`).
- This repository is public. Copying GPL code into it would require licensing all of Alfred under GPL v3 (add its `LICENSE` and keep the notices), or making the repository private. Decide that first if verbatim copying from the newest Jarvis is wanted.

## Built since the last notes
- Automatic microphone gain on every microphone path. Jarvis's own notes: normal speech arrives 20 to 30 dB quieter than the models were trained on, so only a raised voice is heard. This is the most likely reason "Hey" was heard but "Alfred" rarely.
- Hands-free: live text at the top of the screen (needs "Display over other apps"), "Hey Alfred, what time is it" in one breath, alarms/timers/calls done straight away when that permission is on (Android allows it while the panel is visible), otherwise a notification.
- The false "Alfred closed unexpectedly" box after swiping the app away is fixed (a leftover step note alone is no longer treated as a crash on Android 11 and newer).
- New look: charcoal and brass "Wayne Manor" theme, serif headings, crest, status header, bubbles with bold/italic/code/bullets, typing dots, pill input bar with a pulsing mic, greeting by time of day and suggestions. Files: `Theme.kt`, `Ui.kt`.

## Known loose ends
- `Suggestion` in `Theme.kt` is unused and oddly written; delete it next time that file is edited.
- Not tried on the phone: gain, overlay panel, one-breath flow, new UI.
- If the wake word still misses after gain and "Teach my voice": the next step is a second detector (voice detection plus the accurate recogniser, matching the name loosely), at some battery cost.
- Chat's Mic button still uses Google's recogniser; hands-free uses the on-device one.
