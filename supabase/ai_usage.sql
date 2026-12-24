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
