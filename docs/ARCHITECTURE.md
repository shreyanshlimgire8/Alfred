# Averin architecture (Milestone 1)

## Shape of the system

```
Android app (Kotlin/Compose)
   |  1. sign in / sign up  -> Supabase Auth (email + password)
   |  2. HTTPS + Bearer token
   v
Backend (FastAPI)
   |  verifies the token with Supabase Auth
   |  reads/writes data as the *user* (Supabase RLS applies)
   |  calls the AI provider through an adapter
   v
Supabase Postgres            Gemini (swappable)
```

## Multi-user, per-user assistant

The app is a normal multi-tenant app: anyone can install the APK and create an account.

- `conversations`, `messages`, `bot_profiles` all carry `user_id` and have row-level security: `user_id = auth.uid()`.
- The backend forwards the user's own JWT to Supabase, so even a backend bug cannot read another user's rows.
- `bot_profiles` holds the customisation: assistant name and free-text personality/instructions. The backend builds the system prompt per request from it.

## Decisions and trade-offs

| Decision | Why | Trade-off |
|---|---|---|
| Backend validates tokens by calling Supabase `/auth/v1/user` | Works with any Supabase key type, no secrets to manage | One extra network hop per request; can be replaced by local JWKS verification later |
| Backend uses PostgREST with the user's JWT instead of a service key | RLS enforced by the database | Cannot do cross-user admin jobs (add a separate service-role path if ever needed) |
| Provider adapter (`backend/app/ai`) | Model independence | Only Gemini implemented |
| One shared server-side Gemini key with a per-user daily message cap | Users need no setup | In-memory cap resets on restart and is per-instance; move to a DB counter before a public launch |
| Tokens stored in EncryptedSharedPreferences | Keys protected by Android Keystore | Rare device keystore bugs |
| No Android SDK on the dev side; CI builds the APK | You only have a phone | Debug APK only until a signing key is set up |

## Distribution

The output is an Android APK. CI produces a **debug** APK for sideloading. For other people to install it easily you will later want a signed release build, either shared as a direct APK or published through Google Play.

## Roadmap

1. (this milestone) shell, auth, chat, persistence, per-user customisation
2. Push-to-talk voice input + spoken replies
3. Action approval flow + action log table
4. Device integrations (contacts, dialler, notifications) behind explicit permissions and approvals
5. Email, background work via WorkManager, wake word
