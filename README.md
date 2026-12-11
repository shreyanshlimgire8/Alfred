# Alfred

An Android personal AI assistant that **you host yourself**. Nothing is shared: you bring your own free Supabase project, your own backend and your own Gemini API key, and the app simply connects to *your* server. Your chats, your assistant's name and personality, and your API key stay in accounts you control, and nobody else's usage touches your free-tier limits.

- `android/` - Kotlin + Jetpack Compose app (one generic APK for everyone)
- `backend/` - Python (FastAPI) API; talks to your Supabase and your AI provider
- `supabase/schema.sql` - tables + row-level security
- `docs/ARCHITECTURE.md` - decisions and roadmap

Status: **Milestone 1** - connect-to-your-server setup, Supabase sign-in, text chat, saved conversations, per-account assistant customisation. No wake word, calls, email or other integrations yet.

## Set up your own copy (about 15 minutes, all doable from a phone browser)

### 1. Supabase (your database + login)
1. Create a free project at supabase.com.
2. Open **SQL Editor**, paste the contents of `supabase/schema.sql`, run it. (Connecting a project to GitHub does not run this file automatically.)
3. For easiest testing: **Authentication > Providers > Email** and turn off *Confirm email*.
4. From **Project Settings > API** copy the *Project URL* and the *anon public* key.

### 2. Gemini key
Create a free API key in Google AI Studio.

### 3. Deploy the backend (free)
**Vercel:** import this GitHub repo (fork it first if you like), set **Root Directory** to `backend`, and add environment variables:

| Variable | Value |
|---|---|
| `SUPABASE_URL` | your Project URL |
| `SUPABASE_ANON_KEY` | your anon key |
| `GEMINI_API_KEY` | your Gemini key |

Optional: `GEMINI_MODEL`, `DAILY_MESSAGE_LIMIT` (off by default; only useful if you share your backend with other people).

One-tap version: [Deploy with Vercel](https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fshreyanshlimgire8%2Falfred&root-directory=backend&env=SUPABASE_URL,SUPABASE_ANON_KEY,GEMINI_API_KEY)

Any host that runs a Docker container also works (`backend/Dockerfile`), for example Render. You do **not** need your own domain; the free `https://....vercel.app` address is fine. It must start with `https://`.

### 4. Install the app
Download the latest APK from this repo's **Releases** page (or from the **Actions** tab, in the latest *CI* run, artifact `alfred-debug-apk`), and install it on your phone.

### 5. Connect
Open the app, type your backend address (for example `https://my-alfred.vercel.app`), tap **Connect**, then create an account. The app asks your backend for your Supabase address and public key automatically, so there is nothing else to type.

To use a different server later: sign out, then tap **Change server**.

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
