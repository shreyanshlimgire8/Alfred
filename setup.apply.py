import re


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


# ---- only members may use this server
sub('backend/app/config.py', '    history_limit: int = 30\n', '    history_limit: int = 30\n    # Extra people allowed to use this server, comma separated emails. The first account is always the owner.\n    allowed_emails: str = ""\n')
p = 'backend/app/auth.py'
sub(p, '    exp = _jwt_exp(token)\n', '''    await _require_member(user, settings)\n\n    exp = _jwt_exp(token)\n''')
sub(p, 'async def current_user(', '''async def _require_member(user: AuthedUser, settings: Settings) -> None:\n    """Signing up is not enough: the account must be the owner's or on the allowed list."""\n    allowed = {e.strip().lower() for e in settings.allowed_emails.split(",") if e.strip()}\n    if (user.email or "").lower() in allowed:\n        return\n    try:\n        async with httpx.AsyncClient(timeout=10) as client:\n            r = await client.post(\n                f"{settings.supabase_url.rstrip('/')}/rest/v1/rpc/is_member",\n                headers={"apikey": settings.supabase_anon_key, "Authorization": f"Bearer {user.token}"},\n                json={},\n            )\n    except httpx.HTTPError:\n        raise HTTPException(status_code=502, detail="Auth service unreachable")\n    if r.status_code == 404:\n        return  # a database set up before members existed\n    if r.status_code != 200:\n        raise HTTPException(status_code=502, detail="Could not check who may use this server")\n    if r.json() is not True:\n        raise HTTPException(status_code=403, detail="This Alfred belongs to someone else. Set up your own server.")\n\n\nasync def current_user(''')

# ---- one database file for new people
members = '''-- Only members may use the server. The first account to use a fresh install becomes the owner.\ncreate table public.app_members (\n  user_id uuid primary key references auth.users on delete cascade,\n  added_at timestamptz not null default now()\n);\nalter table public.app_members enable row level security;\nrevoke all on public.app_members from anon, authenticated;\ninsert into public.app_members (user_id) select id from auth.users;\n\ncreate function public.is_member() returns boolean\nlanguage plpgsql security definer set search_path = '' as $$\nbegin\n  if auth.uid() is null then return false; end if;\n  perform pg_advisory_xact_lock(727001);\n  if not exists (select 1 from public.app_members) then\n    insert into public.app_members (user_id) values (auth.uid());\n  end if;\n  return exists (select 1 from public.app_members where user_id = auth.uid());\nend $$;\nrevoke execute on function public.is_member() from public, anon;\ngrant execute on function public.is_member() to authenticated;\n'''
open('supabase/members.sql', 'w').write(members)
open('supabase/setup.sql', 'w').write('\n'.join(open(f'supabase/{n}').read() for n in ('schema.sql', 'ai_usage.sql', 'members.sql')))

readme = open('README.md', encoding='utf-8').read()
i = readme.index('## Set up your own copy')
j = readme.index('## Privacy model')
steps = '''## Set up your own copy (three steps, from a phone browser)\n\n1. **Database:** create a free project at supabase.com, open **SQL Editor**, paste all of `supabase/setup.sql` and run it. Under **Authentication > Providers > Email**, turn off *Confirm email*.\n2. **Server:** get a free Gemini key in Google AI Studio, then tap [Deploy with Vercel](https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fshreyanshlimgire8%2FAlfred&root-directory=backend&env=SUPABASE_URL,SUPABASE_ANON_KEY,GEMINI_API_KEY). It asks for your Supabase *Project URL*, *anon* key (both under Project Settings > API) and the Gemini key.\n3. **App:** install the APK (Releases page, or the latest CI run under Actions), enter your server address, and create your account. The app then walks you through phone permissions.\n\nThe first account owns the server; others are refused. To let someone else in, set `ALLOWED_EMAILS` (comma separated) in Vercel and redeploy. Once everyone has signed up you can also turn off new sign-ups in Supabase.\n\n'''
open('README.md', 'w', encoding='utf-8').write(readme[:i] + steps + readme[j:])

# ---- phone setup screen
p = 'android/app/src/main/java/com/alfred/app/ChatScreen.kt'
s = open(p, encoding='utf-8').read()
s, n = re.subn(r'(\nfun ChatScreen\([^\n]*\{\n)', r'\1    FirstRun()\n', s, count=1)
assert n == 1
open(p, 'w', encoding='utf-8').write(s)
sub(p, '    if (projects) ProjectsScreen { projects = false }\n', '    if (projects) ProjectsScreen { projects = false }\n    var phone by rememberSaveable { mutableStateOf(false) }\n    if (phone) PhoneSetup { phone = false }\n')
sub(p, 'DrawerItem("Projects & instructions", Icons24.EDIT) { close { projects = true } }\n', 'DrawerItem("Projects & instructions", Icons24.EDIT) { close { projects = true } }\n                DrawerItem("Set up phone", Icons24.GUIDE) { close { phone = true } }\n')
