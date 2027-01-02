# Alfred

An Android personal AI assistant that **you host yourself**. Nothing is shared: you bring your own free Supabase project, your own backend and your own Gemini API key, and the app simply connects to *your* server. Your chats, your assistant's name and personality, and your API key stay in accounts you control, and nobody else's usage touches your free-tier limits.

- `android/` - Kotlin + Jetpack Compose app (one generic APK for everyone)
- `backend/` - Python (FastAPI) API; talks to your Supabase and your AI provider
- `supabase/schema.sql` - tables + row-level security
- `docs/ARCHITECTURE.md` - decisions and roadmap

Status: **Milestone 1** - connect-to-your-server setup, Supabase sign-in, text chat, saved conversations, per-account assistant customisation. No wake word, calls, email or other integrations yet.

## Set up your own private Alfred

1. **[Set up my server](https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fshreyanshlimgire8%2FAlfred&root-directory=backend&project-name=alfred&stores=%5B%7B%22type%22%3A%22integration%22%2C%22integrationSlug%22%3A%22supabase%22%2C%22productSlug%22%3A%22supabase%22%7D%5D)**: sign in to Vercel with GitHub, accept the free Supabase database and press Deploy. Vercel puts a copy of Alfred in your own GitHub and gives you a server address. There is nothing to copy or paste.
2. Install the APK, enter your server address and create your account. The first account is the owner.
3. Paste a free Gemini key from aistudio.google.com on the setup screen, and allow the permissions you want.

Nobody else can create an account on your server unless you invite their email (menu, **Keys & people**).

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
