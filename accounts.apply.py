def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


# ---- server: keys from the app, names the one-button database uses, self-setup
p = 'backend/app/config.py'
s = open(p, encoding='utf-8').read()
s = s.replace('    supabase_anon_key: str\n', '    supabase_anon_key: str = ""\n')
s = s.replace('    history_limit: int = 30\n', '    history_limit: int = 30\n    supabase_publishable_key: str = ""\n    supabase_service_role_key: str = ""\n    supabase_secret_key: str = ""\n    postgres_url_non_pooling: str = ""\n')
i = s.index('@lru_cache')
s = s[:i] + '''# AI keys the person typed into the app, for this request only.
KEYS: ContextVar[dict | None] = ContextVar("alfred_keys", default=None)


@lru_cache
def base_settings() -> Settings:
    settings = Settings()
    if not settings.supabase_anon_key:
        settings.supabase_anon_key = settings.supabase_publishable_key
    return settings


def get_settings() -> Settings:
    keys = KEYS.get()
    return base_settings().model_copy(update=keys) if keys else base_settings()


get_settings.cache_clear = base_settings.cache_clear
'''
s = 'from contextvars import ContextVar\n' + s if not s.startswith('"""') else s.replace('from functools import lru_cache', 'from contextvars import ContextVar\nfrom functools import lru_cache')
open(p, 'w', encoding='utf-8').write(s)

p = 'backend/app/main.py'
sub(p, 'app.include_router(assist_router)\n', '''class _Setup:
    """Takes the AI keys the app sends, and prepares a brand new database."""

    def __init__(self, inner):
        self.inner = inner

    async def __call__(self, scope, receive, send):
        if scope["type"] == "http":
            headers = dict(scope["headers"])
            keys = {}
            for header, name in ((b"x-alfred-gemini-key", "gemini_api_key"), (b"x-alfred-tavily-key", "tavily_api_key")):
                value = headers.get(header, b"").decode("ascii", "ignore").strip()
                if value:
                    keys[name] = value[:200]
            config.KEYS.set(keys)
            try:
                url = config.base_settings().postgres_url_non_pooling
            except ValueError:
                url = ""
            await ensure_schema(url)
        await self.inner(scope, receive, send)


app.add_middleware(_Setup)
app.include_router(accounts_router)
app.include_router(assist_router)
''')
sub(p, 'from .actions import _S, _tool\n', 'from . import config\nfrom .accounts import router as accounts_router\nfrom .actions import _S, _tool\nfrom .setup_db import ensure_schema\n')
sub('backend/requirements.txt', 'pydantic-settings>=2.5\n', 'pydantic-settings>=2.5\nasyncpg>=0.29\n')

# ---- database file for new installs
invites = '''
create table public.app_invites (email text primary key, added_at timestamptz not null default now());
alter table public.app_invites enable row level security;
revoke all on public.app_invites from anon, authenticated;

create function public.is_owner() returns boolean language sql security definer set search_path = '' as $$
  select exists (select 1 from public.app_members where user_id = auth.uid()
    and added_at = (select min(added_at) from public.app_members)) $$;

create function public.list_invites() returns setof text language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_owner() then raise exception 'Only the owner can do that'; end if;
  return query select email from public.app_invites order by added_at;
end $$;

create function public.add_invite(p_email text) returns void language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_owner() then raise exception 'Only the owner can do that'; end if;
  insert into public.app_invites (email) values (lower(trim(p_email))) on conflict do nothing;
end $$;

create function public.remove_invite(p_email text) returns void language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_owner() then raise exception 'Only the owner can do that'; end if;
  delete from public.app_invites where email = lower(trim(p_email));
  delete from public.app_members m using auth.users u
    where m.user_id = u.id and lower(u.email) = lower(trim(p_email))
    and m.added_at > (select min(added_at) from public.app_members);
end $$;

create or replace function public.is_member() returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then return false; end if;
  perform pg_advisory_xact_lock(727001);
  if not exists (select 1 from public.app_members) or exists (
    select 1 from public.app_invites i join auth.users u on lower(u.email) = i.email where u.id = auth.uid()
  ) then
    insert into public.app_members (user_id) values (auth.uid()) on conflict do nothing;
  end if;
  return exists (select 1 from public.app_members where user_id = auth.uid());
end $$;

create function public.only_invited() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if exists (select 1 from public.app_members)
     and not exists (select 1 from public.app_invites where email = lower(new.email)) then
    raise exception 'Sign up is by invitation';
  end if;
  new.email_confirmed_at := coalesce(new.email_confirmed_at, now());
  return new;
end $$;
create trigger only_invited before insert on auth.users for each row execute function public.only_invited();

revoke execute on function public.is_owner(), public.list_invites(), public.add_invite(text), public.remove_invite(text), public.only_invited() from public, anon;
grant execute on function public.is_owner(), public.list_invites(), public.add_invite(text), public.remove_invite(text) to authenticated;
'''
open('supabase/invites.sql', 'w').write(invites)
full = '\n'.join(open(f'supabase/{n}').read() for n in ('schema.sql', 'ai_usage.sql', 'members.sql', 'invites.sql'))
for path in ('supabase/setup.sql', 'backend/app/setup.sql'):
    open(path, 'w').write(full)

# ---- README: the one button
readme = open('README.md', encoding='utf-8').read()
i = readme.index('## Set up your own copy')
j = readme.index('## Privacy model')
button = ('https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fshreyanshlimgire8%2FAlfred'
          '&root-directory=backend&project-name=alfred'
          '&stores=%5B%7B%22type%22%3A%22integration%22%2C%22integrationSlug%22%3A%22supabase%22%2C%22productSlug%22%3A%22supabase%22%7D%5D')
open('README.md', 'w', encoding='utf-8').write(readme[:i] + f'''## Set up your own private Alfred

1. **[Set up my server]({button})**: sign in to Vercel with GitHub, accept the free Supabase database and press Deploy. Vercel puts a copy of Alfred in your own GitHub and gives you a server address. There is nothing to copy or paste.
2. Install the APK, enter your server address and create your account. The first account is the owner.
3. Paste a free Gemini key from aistudio.google.com on the setup screen, and allow the permissions you want.

Nobody else can create an account on your server unless you invite their email (menu, **Keys & people**).

''' + readme[j:])

# ---- app
A = 'android/app/src/main/java/com/alfred/app/'
sub(A + 'Data.kt', 'chain.proceed(ClientHints.decorate(chain.request()))', 'chain.proceed(Keys.addTo(ClientHints.decorate(chain.request())))')
sub(A + 'Data.kt', '    suspend fun signUp(email: String, password: String): Session? {\n', '''    suspend fun signUp(email: String, password: String): Session? {
        // The server makes a ready-to-use account and refuses people who were not invited.
        val made = Http.execute(
            Request.Builder().url(server().backendUrl + "/signup").post(
                buildJsonObject {
                    put("email", email)
                    put("password", password)
                }.toString().toRequestBody(Http.jsonMedia),
            ).build(),
        )
        if (made.first in 200..299) return signIn(email, password)
        if (made.first != 404 && made.first != 501) {
            val why = runCatching { org.json.JSONObject(made.second).getString("detail") }.getOrDefault("Could not sign up.")
            throw ApiException(made.first, why)
        }
''')
sub(A + 'PhoneSetup.kt', '            Step("Microphone,', '            KeyFields()\n            Step("Microphone,')
p = A + 'ChatScreen.kt'
sub(p, '    if (projects) ProjectsScreen { projects = false }\n', '    if (projects) ProjectsScreen { projects = false }\n    var keys by rememberSaveable { mutableStateOf(false) }\n    if (keys) KeysScreen { keys = false }\n')
sub(p, 'DrawerItem("Set up phone", Icons24.GUIDE) { close { phone = true } }\n', 'DrawerItem("Set up phone", Icons24.GUIDE) { close { phone = true } }\n                DrawerItem("Keys & people", Icons24.EDIT) { close { keys = true } }\n')
