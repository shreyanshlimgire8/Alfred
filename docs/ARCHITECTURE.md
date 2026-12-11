# Averin architecture (Milestone 1)

## Self-hosted by design

There is no central Averin server or database. Each person deploys their own copy:

```
Android app (generic APK)
   |  0. user enters their backend address; app fetches GET /config
   |  1. sign in / sign up  -> user's own Supabase Auth
   |  2. HTTPS + Bearer token
   v
User's backend (FastAPI, e.g. on Vercel)
   |  verifies the token with that Supabase project
   |  reads/writes data as the *user* (Supabase RLS applies)
   |  calls the AI provider through an adapter, with the owner's key
   v
User's Supabase Postgres           Gemini (swappable)
```

Why: the project owner pays for and holds nothing for other people, free-tier limits are never shared, and each person's data and API key stay in accounts they control.

## Per-account assistant

`bot_profiles` holds the assistant name and personality text; the backend builds the system prompt from it on each request. `conversations`, `messages` and `bot_profiles` all have row-level security (`user_id = auth.uid()`), and the backend forwards the user's own JWT to Supabase, so even a backend bug cannot read another account's rows.

## Decisions and trade-offs

| Decision | Why | Trade-off |
|---|---|---|
| Bring-your-own backend + Supabase + key | No shared cost, no shared data | Setup takes ~15 minutes and three accounts; updates (new backend code, new SQL) are applied by each person |
| App asks the backend for `/config` (Supabase URL + anon key) | User types one address instead of three values | Backend must be trusted (it receives the token anyway) |
| HTTPS-only backend address | Android blocks cleartext by default | No plain-HTTP local testing from a phone |
| Backend validates tokens via Supabase `/auth/v1/user` | Works with any Supabase key type | Extra network hop per request |
| Backend uses PostgREST with the user's JWT | RLS enforced by the database | No cross-user admin jobs |
| Provider adapter (`backend/app/ai`) | Model independence | Only Gemini implemented |
| Optional per-user daily cap (off by default) | Useful if one backend serves several people | In-memory, resets on restart and per serverless instance |
| Tokens and server address in EncryptedSharedPreferences | Keys protected by Android Keystore | Rare device keystore bugs |

## Distribution

CI builds one generic APK that contains no secrets or server addresses. Pushing a tag like `v0.1.0` attaches it to a GitHub Release. It is currently a **debug** build: debug builds are signed with a key that CI regenerates, so installing a newer build over an older one can fail until the user uninstalls first. Fix before wider sharing: create a fixed release keystore and store it as a GitHub secret.

## Roadmap

1. (this milestone) shell, setup, auth, chat, persistence, per-account customisation
2. Fixed signing key + signed release APK
3. Push-to-talk voice input + spoken replies
4. Action approval flow + action log table
5. Device integrations (contacts, dialler, notifications) behind explicit permissions and approvals
6. Email, background work via WorkManager, wake word
