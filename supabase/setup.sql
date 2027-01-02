-- Alfred schema. Run once in the Supabase SQL editor.
create extension if not exists pgcrypto;

create table if not exists public.conversations (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  title text not null default 'New chat',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.messages (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  role text not null check (role in ('user', 'assistant', 'system')),
  content text not null,
  created_at timestamptz not null default now()
);

-- One customised assistant per user.
create table if not exists public.bot_profiles (
  user_id uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  bot_name text not null default 'Alfred' check (char_length(bot_name) between 1 and 40),
  instructions text not null default '' check (char_length(instructions) <= 2000),
  updated_at timestamptz not null default now()
);

-- Actions Alfred ran on the phone, with the result the phone reported (audit trail).
-- 'proposed' = sent to the phone, not yet reported; 'done'/'failed' = reported by the phone.
-- 'approved'/'rejected' only exist for rows made by older app versions.
create table if not exists public.actions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  message_id uuid not null references public.messages(id) on delete cascade,
  name text not null,
  args jsonb not null default '{}'::jsonb,
  summary text not null,
  status text not null default 'proposed',
  created_at timestamptz not null default now(),
  decided_at timestamptz
);
alter table public.actions drop constraint if exists actions_status_check;
alter table public.actions
  add constraint actions_status_check
  check (status in ('proposed', 'done', 'failed', 'approved', 'rejected'));

create index if not exists messages_conversation_idx on public.messages (conversation_id, created_at);
create index if not exists conversations_user_idx on public.conversations (user_id, updated_at desc);
create index if not exists actions_message_idx on public.actions (message_id);
create index if not exists actions_conversation_idx on public.actions (conversation_id);

alter table public.conversations enable row level security;
alter table public.messages enable row level security;
alter table public.bot_profiles enable row level security;
alter table public.actions enable row level security;

-- Newer Supabase projects do not grant API access to new tables automatically.
-- Signed-in users only (not anon); row-level security below limits them to their own rows.
grant usage on schema public to authenticated;
grant select, insert, update, delete on public.conversations to authenticated;
grant select, insert, update, delete on public.messages to authenticated;
grant select, insert, update, delete on public.bot_profiles to authenticated;
grant select, insert, update on public.actions to authenticated;

drop policy if exists "own conversations" on public.conversations;
create policy "own conversations" on public.conversations
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

drop policy if exists "own messages" on public.messages;
create policy "own messages" on public.messages
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (
    user_id = (select auth.uid())
    and exists (
      select 1 from public.conversations c
      where c.id = conversation_id and c.user_id = (select auth.uid())
    )
  );

drop policy if exists "own bot profile" on public.bot_profiles;
create policy "own bot profile" on public.bot_profiles
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

drop policy if exists "own actions" on public.actions;
create policy "own actions" on public.actions
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (
    user_id = (select auth.uid())
    and exists (
      select 1 from public.messages m
      where m.id = message_id and m.user_id = (select auth.uid())
    )
  );

-- Keeps conversations.updated_at fresh without an extra API call per message.
create or replace function public.touch_conversation()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  update public.conversations set updated_at = now() where id = new.conversation_id;
  return new;
end;
$$;
revoke execute on function public.touch_conversation() from public, anon, authenticated;

drop trigger if exists messages_touch_conversation on public.messages;
create trigger messages_touch_conversation
  after insert on public.messages
  for each row execute function public.touch_conversation();

-- Gemini usage per request, shown in the app's usage dashboard. Already applied to the Alfred project.
create table if not exists public.ai_usage (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  model text not null check (char_length(model) <= 60),
  input_tokens integer not null default 0 check (input_tokens >= 0),
  output_tokens integer not null default 0 check (output_tokens >= 0),
  status integer not null default 200
);
create index if not exists ai_usage_user_time on public.ai_usage (user_id, created_at desc);
alter table public.ai_usage enable row level security;
revoke all on public.ai_usage from anon;
grant select, insert on public.ai_usage to authenticated;
create policy "read own usage" on public.ai_usage for select to authenticated using ((select auth.uid()) = user_id);
create policy "add own usage" on public.ai_usage for insert to authenticated with check ((select auth.uid()) = user_id);

-- Only members may use the server. The first account to use a fresh install becomes the owner.
create table public.app_members (
  user_id uuid primary key references auth.users on delete cascade,
  added_at timestamptz not null default now()
);
alter table public.app_members enable row level security;
revoke all on public.app_members from anon, authenticated;
insert into public.app_members (user_id) select id from auth.users;

create function public.is_member() returns boolean
language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then return false; end if;
  perform pg_advisory_xact_lock(727001);
  if not exists (select 1 from public.app_members) then
    insert into public.app_members (user_id) values (auth.uid());
  end if;
  return exists (select 1 from public.app_members where user_id = auth.uid());
end $$;
revoke execute on function public.is_member() from public, anon;
grant execute on function public.is_member() to authenticated;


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
