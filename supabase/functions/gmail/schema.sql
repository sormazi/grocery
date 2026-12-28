-- Makes each sign-in request work once. Only the gmail function uses it.
begin;
create table public.gmail_nonces(nonce text primary key,used_at timestamptz not null default now());
alter table public.gmail_nonces enable row level security;
revoke all on public.gmail_nonces from anon,authenticated;
create function public.gmail_nonce(value text) returns boolean
language plpgsql security definer set search_path='' as $$
begin
 delete from public.gmail_nonces where used_at<now()-interval '1 hour';
 insert into public.gmail_nonces(nonce) values(value) on conflict do nothing;
 return found;
end $$;
revoke execute on function public.gmail_nonce(text) from public;
revoke execute on function public.gmail_nonce(text) from anon,authenticated;
grant execute on function public.gmail_nonce(text) to service_role;
commit;
