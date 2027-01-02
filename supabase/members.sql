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
