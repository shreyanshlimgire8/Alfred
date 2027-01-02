# Alfred

An Android personal AI assistant that **you host yourself**. Nothing is shared: you bring your own free Supabase project, your own backend and your own Gemini API key, and the app simply connects to *your* server. Your chats, your assistant's name and personality, and your API key stay in accounts you control, and nobody else's usage touches your free-tier limits.

- `android/` - Kotlin + Jetpack Compose app (one generic APK for everyone)
- `backend/` - Python (FastAPI) API; talks to your Supabase and your AI provider
- `supabase/schema.sql` - tables + row-level security
- `docs/ARCHITECTURE.md` - decisions and roadmap

Status: **Milestone 1** - connect-to-your-server setup, Supabase sign-in, text chat, saved conversations, per-account assistant customisation. No wake word, calls, email or other integrations yet.

## Set up your own copy (three steps, from a phone browser)

1. **Database:** create a free project at supabase.com, open **SQL Editor**, paste all of `supabase/setup.sql` and run it. Under **Authentication > Providers > Email**, turn off *Confirm email*.
2. **Server:** get a free Gemini key in Google AI Studio, then tap [Deploy with Vercel](https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fshreyanshlimgire8%2FAlfred&root-directory=backend&env=SUPABASE_URL,SUPABASE_ANON_KEY,GEMINI_API_KEY). It asks for your Supabase *Project URL*, *anon* key (both under Project Settings > API) and the Gemini key.
3. **App:** install the APK (Releases page, or the latest CI run under Actions), enter your server address, and create your account. The app then walks you through phone permissions.

The first account owns the server; others are refused. To let someone else in, set `ALLOWED_EMAILS` (comma separated) in Vercel and redeploy. Once everyone has signed up you can also turn off new sign-ups in Supabase.

## Privacy model
- The Supabase *anon* key is designed to be public; row-level security restricts every row to its owner.
- Your Gemini key lives only in your backend's environment variables, never in the app.
- Only connect the app to a backend you trust: it receives your sign-in token and messages.

## Local backend development

```
cd backend
pip install -r requirements-dev.txt
cp .env.example .env   # fill in values
pytest -q
uvicorn app.main:app --reload
```
