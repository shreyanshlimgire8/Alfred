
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
