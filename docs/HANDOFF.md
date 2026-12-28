# Alfred handoff (28 December 2026)

Read this first. It is newer than STATUS.md, TASKS.md, JARVIS_AUDIT.md and CHANGES_21_DEC.md.

## Where things stand

Builds after CI run 88 are mostly untested on the phone. Phone reports so far: a two-part task looped on dark
mode, and a voice message went as text (both fixed in code, not retested). Test list: `docs/TESTS.md`.

## What exists (under `android/app/src/main/java/com/alfred/app/` unless noted)

| Area | Main files |
|---|---|
| Wake word, hands-free, live voice (beta) | `voice/` |
| Phone control, task log and replay | `access/PhoneControl.kt`, `PhoneAgent.kt`, `TaskLog.kt` |
| Instant commands without AI, app matching | `InstantCommands.kt`, `AppMatcher.kt` |
| Show me how | `Guide.kt` |
| Calls with a spoken message, WhatsApp audio | `access/CallAndSpeak.kt` |
| Calendar, notifications, screen help, announcements | `PhoneContext.kt` |
| Watch alerts, message reminders, driving mode | `Watch.kt` |
| Routines, triggers, settings by message | `Automation.kt` |
| Camera, share to Alfred, bubble | `CameraActivity.kt`, `ShareActivity.kt`, `Bubble.kt` |
| Server | `backend/app/` (`see.py`, `ai/__init__.py`, `hints.py`) |

Parts of `SharedText.kt` and `AppMatcher.kt` come from judejulius/jarvis at its MIT commit 746f3a4
(`THIRD_PARTY_NOTICES.md`). Do not copy its later GPL versions: the owner does not want Alfred to be GPL.

## Left

Fix what testing finds. Then: tick check for group WhatsApp sends, one Settings hub, wake word accuracy,
email (needs the owner's Google sign-in setup), smart home (no devices yet), offline model (owner's phone
is a Moto G64; Qwen3.5 2B did best in his test), his orb design.

## Working notes

- The sandbox cannot compile Android and has no git login: run backend tests locally, push with the GitHub
  connector, let CI build.
- After a push, fetch and compare with the local copy.
- Check a build with one look at the repository Actions page.
- Vercel deploys the backend from `main`.
