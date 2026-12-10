# Averin

An Android personal AI assistant. **Every person who installs the app signs up with their own account and gets their own customised assistant** (name, personality, instructions) and their own private chat history.

- `android/` - Kotlin + Jetpack Compose app (produces the APK)
- `backend/` - Python (FastAPI) API; talks to Supabase and the AI provider
- `supabase/schema.sql` - database tables + row-level security (each user can only see their own data)
- `docs/ARCHITECTURE.md` - decisions and roadmap

Status: **Milestone 1** - app shell, Supabase auth, authenticated backend calls, text chat, persistent conversations, per-user assistant customisation. No wake word, calls, email or other integrations yet.

## Setup (works from a phone browser, no PC needed)

### 1. Supabase (database + login)
1. Create a free project at supabase.com.
2. Open **SQL Editor**, paste the contents of `supabase/schema.sql`, run it.
3. (Easiest for testing) **Authentication > Providers > Email**: turn off *Confirm email*. Leave it on for a public release.
4. From **Project Settings > API** copy the *Project URL* and the *anon public* key.

### 2. AI provider
Get a free Gemini API key from Google AI Studio.

### 3. Deploy the backend
Deploy the `backend/` folder as a Docker web service (for example on Render's free tier; root directory `backend`). Set these environment variables:

| Variable | Value |
|---|---|
| `SUPABASE_URL` | your Project URL |
| `SUPABASE_ANON_KEY` | your anon key |
| `GEMINI_API_KEY` | your Gemini key |

Optional: `GEMINI_MODEL`, `DAILY_MESSAGE_LIMIT` (per user, default 100). Note the public URL of the service.

### 4. Build the APK
In this GitHub repo: **Settings > Secrets and variables > Actions**, add:

- `AVERIN_SUPABASE_URL`
- `AVERIN_SUPABASE_ANON_KEY`
- `AVERIN_BACKEND_URL` (the backend's public https URL)

Then **Actions > CI > Run workflow**. When it finishes, open the run and download the `averin-debug-apk` artifact (a zip containing the APK), unzip it on your phone and install it.

## Local backend development

```
cd backend
pip install -r requirements-dev.txt
cp .env.example .env   # fill in values
pytest -q
uvicorn app.main:app --reload
```
