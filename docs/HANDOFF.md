# Alfred handoff (29 December 2026)

Read this first. It is newer than STATUS.md, TASKS.md, JARVIS_AUDIT.md and CHANGES_21_DEC.md.

## Where things stand

Latest: CI run 115 and UI test run 3 passed with no crashes. The newest design (logo icon, fonts, colours,
home, drawer, settings) has not been seen on the phone yet. Most features since CI run 88 are untested on
the phone; the test list is `docs/TESTS.md`.

Phone reports fixed in code, not retested: two-part tasks looped; spoken call refused or silent; voice
messages short and incomplete; bubble and assistant gesture opened the app.

## Owner rules

- His name is Shreyansh. Alfred should use it, never "the owner".
- Do not make Alfred GPL. Code from judejulius/jarvis only from its MIT commit 746f3a4
  (`THIRD_PARTY_NOTICES.md`).
- Save tokens, put work in few commits that will not fail, check builds once.
- If he asks for a plan, or says he is only telling, do not build.
- Design: better looking than the Claude app, Claude-like feel, no Claude logo or name. His logo is the icon.

## What exists (under `android/app/src/main/java/com/alfred/app/` unless noted)

| Area | Main files |
|---|---|
| Design: colours, fonts, icons | `Theme.kt`, `res/drawable/ic_alfred_fg.xml`, `scripts/fetch-assets.sh` |
| Home, chat, drawer | `ChatScreen.kt` (`Ui.kt` routes screens) |
| Settings pages | `SettingsScreen.kt`, `MoreSettings.kt` |
| Wake word, hands-free, live voice (beta) | `voice/`, `Talk.kt` (bubble and assistant gesture) |
| Phone control, task log and replay | `access/PhoneControl.kt`, `PhoneAgent.kt`, `TaskLog.kt` |
| Instant commands without AI | `InstantCommands.kt`, `AppMatcher.kt` |
| Show me how | `Guide.kt` |
| Spoken calls, WhatsApp audio | `access/CallAndSpeak.kt` |
| Calendar, notifications, screen help | `PhoneContext.kt` |
| Watch alerts, reminders, driving mode | `Watch.kt` |
| Routines, triggers, settings by message | `Automation.kt` |
| Camera, share, bubble | `CameraActivity.kt`, `ShareActivity.kt`, `Bubble.kt` |
| Server | `backend/app/` (`see.py`, `ai/__init__.py`, `hints.py`) |

## Left

Fix what testing finds. Then: tick check for group WhatsApp sends, wake word accuracy, email (needs his
Google sign-in setup), smart home (no devices yet), offline model (Moto G64; Qwen3.5 2B did best in his
test), orb (he supplies the design). He can upload `branding/logo.png` or `.jpg` to use his exact logo
render as the icon (the current one is a vector redraw).

## Working notes

- The sandbox cannot compile Android and has no git login: run backend tests locally, push with the GitHub
  connector, let CI build. After a push, fetch and compare.
- UI test: `.github/workflows/ui-test.yml` runs the app on an emulator and pushes screenshots to the
  `ui-shots` branch (`git fetch origin ui-shots`). Sample screens come from the debug-only `PreviewActivity`.
  It cannot sign in, call or use WhatsApp.
- Vercel deploys the backend from `main`.
