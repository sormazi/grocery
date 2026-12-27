-- Tells the notify function when a member changes a shared list. Nothing is sent until push_target has a row.
begin;
do $$ begin
 if exists(select from pg_available_extensions where name='pg_net') then create extension if not exists pg_net; end if;
end $$;
create table public.push_devices (
 token text primary key check (length(token) between 20 and 4096),
 user_id uuid not null references auth.users on delete cascade,
 seen timestamptz not null default now()
);
create index push_devices_user on public.push_devices(user_id);
-- One row per sync. The random id is the only thing sent to the function, and it works once.
create table public.push_queue (
 id uuid primary key default gen_random_uuid(),
 household uuid not null references public.households on delete cascade,
 after_seq bigint not null,
 upto bigint not null,
 queued timestamptz not null default now()
);
create table public.push_target (
 only_one boolean primary key default true check (only_one),
 url text not null check (url like 'https://%')
);
alter table public.push_devices enable row level security;
alter table public.push_queue enable row level security;
alter table public.push_target enable row level security;
revoke all on public.push_devices,public.push_queue,public.push_target from public,anon,authenticated;

create function public.push_changes() returns trigger
language plpgsql security definer set search_path='' as $$
declare
 target text;
 ticket uuid;
begin
 select url into target from public.push_target;
 if target is null or not exists(select from public.house_members m join public.push_devices d on d.user_id=m.user_id
   where m.household=new.id and m.user_id is distinct from auth.uid()) then return null; end if;
 delete from public.push_queue where queued<now()-interval '1 hour';
 insert into public.push_queue(household,after_seq,upto) values(new.id,old.revision,new.revision) returning id into ticket;
 perform net.http_post(url:=target,body:=jsonb_build_object('id',ticket));
 return null;
exception when others then return null; -- A failed notification must never fail the sync.
end $$;
create trigger push_changes after update of revision on public.households
 for each row when (new.revision>old.revision) execute function public.push_changes();

create function public.push_device(device text,enabled boolean default true) returns void
language plpgsql security definer set search_path='' as $$
declare me uuid := auth.uid();
begin
 if me is null then raise exception 'unauthorized'; end if;
 if not enabled then
   delete from public.push_devices where token=device and user_id=me;
   return;
 end if;
 insert into public.push_devices(token,user_id) values(device,me)
   on conflict(token) do update set user_id=me,seen=now();
 delete from public.push_devices where user_id=me and token not in
   (select token from public.push_devices where user_id=me order by seen desc,token=device desc limit 10);
end $$;

create function public.push_take(ticket uuid) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 q public.push_queue;
 who uuid;
begin
 delete from public.push_queue where id=ticket returning * into q;
 if q.id is null then return null; end if;
 -- Every change in one sync has the same author.
 select actor into who from public.house_changes where household=q.household and seq=q.upto;
 return jsonb_build_object('house',q.household,
 'list',(select name from public.households where id=q.household),
 'who',(select split_part(email,'@',1) from auth.users where id=who),
 'changes',(select jsonb_agg(jsonb_build_object('kind',payload->>'kind',
   'rows',case when payload->>'kind' in ('list','buy') then payload->'rows' end) order by seq)
   from public.house_changes where household=q.household and seq>q.after_seq and seq<=q.upto),
 'devices',coalesce((select jsonb_agg(jsonb_build_object('token',d.token,'user',d.user_id))
   from public.house_members m join public.push_devices d on d.user_id=m.user_id
   where m.household=q.household and m.user_id<>who),'[]'::jsonb));
end $$;

create function public.push_forget(device text) returns void
language sql security definer set search_path='' as $$ delete from public.push_devices where token=device $$;

revoke execute on function public.push_changes(),public.push_device(text,boolean),public.push_take(uuid),public.push_forget(text)
 from public,anon,authenticated;
grant execute on function public.push_device(text,boolean) to authenticated;
grant execute on function public.push_take(uuid),public.push_forget(text) to service_role;
commit;
