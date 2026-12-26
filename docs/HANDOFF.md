# Alfred handoff (26 December 2026)

Read this first. It is newer than STATUS.md, TASKS.md, JARVIS_AUDIT.md and CHANGES_21_DEC.md.

## Where things stand

Latest app build: CI run 92 (passed). The builds after run 88 have not been reported as tested on the phone.

## What exists

| Area | Main files |
|---|---|
| Wake word and hands-free | `voice/WakeWordService.kt`, `HandsFree.kt`, `FastListener.kt`, `BargeIn.kt`, `EchoFilter.kt` |
| Live voice (Gemini 4 Live, beta, off by default) | `voice/LiveSession.kt`, `backend/app/live.py` |
| Pop-up sheet and light | `voice/AlfredIsland.kt`, `OrbView.kt` (owner will supply the orb design) |
| Phone control | `access/PhoneControl.kt`, `PhoneAgent.kt`, `Eyes.kt` (screenshots), `WorkPill.kt` |
| Scheduled tasks, auto chat | `access/Scheduler.kt`, `AutoChat.kt`, `TaskCommand.kt` |
| Settings and UI | `SettingsScreen.kt`, `MoreSettings.kt`, `Ui.kt`, `Theme.kt` |
| Models, memory, location, usage | `ClientHints.kt`, `Usage.kt`, `backend/app/hints.py`, `ai/__init__.py`, `ai/usage.py`, `supabase/ai_usage.sql` |
| Calendar and notification reading | `PhoneContext.kt` |
| Spoken call, audio message | `access/CallAndSpeak.kt` |
| Camera eyes | `CameraActivity.kt`, `backend/app/see.py` |
| Watch and alert | `Watch.kt` (rules are memories starting "watch:") |

## Still to build

1. (Built, untested on phone) Task log in Settings: `access/TaskLog.kt`.
2. (Partly built, untested) WhatsApp direct send now checks the tick. Group and agent sends are not checked yet.
3. (Done) `docs/TESTS.md`.
4. One Settings hub that absorbs Voice Lab.
5. Wake word accuracy.
6. Jarvis abilities: notifications and calendar reading are built (untested, not in live voice). Also built, untested: spoken calls, WhatsApp audio, briefing, screen help, message announcements. Routines use memory. Camera eyes and watch alerts are built, untested. Next: Settings hub, driving mode, missions. Email and smart home (no devices yet) are left.
7. (Built, untested) Default assistant through the ASSIST intent.
8. Local model for offline use (later).
9. The owner's orb design, when he sends it.

## Open reports to verify on the phone

- Phone tasks sometimes get stuck (send-once and recovery added in run 89).
- WhatsApp group message failed: cause was a 10 s phone timeout (fixed in run 88).
- Confirmation pop-up appearing: setting reset to off in run 88.
- Live voice has never been run against Google; it falls back to the normal way if it cannot start.

## Quota

- Gemini 4 Live lists no free daily request cap (65,000 tokens per minute).
- Stronger text models have small free daily limits, so phone steps and everyday chat use light models.
- Live voice usage is not counted in the usage dashboard.

## Working notes

- The sandbox cannot compile Android and has no git login: run backend tests locally, push with the GitHub connector, let CI build.
- After a push, fetch and compare with the local copy.
- Check a build with one look at the repository Actions page.
- Vercel deploys the backend from `main`.
