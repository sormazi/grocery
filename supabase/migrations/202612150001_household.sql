begin;
create table public.households (
 id uuid primary key default gen_random_uuid(),
 owner_id uuid not null references auth.users on delete cascade,
 revision bigint not null default 0
);
create table public.house_members (
 user_id uuid primary key references auth.users on delete cascade,
 household uuid not null references public.households on delete cascade,
 joined_at timestamptz default now()
);
create index members_by_house on public.house_members(household);
create table public.house_invites (
 token uuid primary key default gen_random_uuid(),
 household uuid unique references public.households on delete cascade,
 expires timestamptz not null default now() + interval '24 hours'
);
create table public.house_changes (
 household uuid references public.households on delete cascade,
 seq bigint not null,
 op uuid not null,
 actor uuid not null,
 recorded_at timestamptz not null default now(),
 payload jsonb not null,
 primary key(household, seq), unique(household, op)
);
alter table public.households enable row level security;
alter table public.house_members enable row level security;
alter table public.house_invites enable row level security;
alter table public.house_changes enable row level security;
revoke all on public.households,public.house_members,public.house_changes,public.house_invites from public, anon, authenticated;
grant select on public.households, public.house_members to authenticated;
create policy own_membership on public.house_members for select to authenticated using(user_id=auth.uid());
create policy household_updates on public.households for select to authenticated using
 (exists(select from public.house_members m where m.household=id and m.user_id=auth.uid()));
alter publication supabase_realtime add table public.households, public.house_members;

create function public.grocery(command text, house uuid default null, arg uuid default null,
 after_seq bigint default 0, ops jsonb default '[]') returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 me uuid := auth.uid();
 h uuid;
 owner uuid;
 change jsonb;
 n bigint;
 invite uuid;
begin
 if me is null then raise exception 'unauthorized'; end if;
 perform pg_advisory_xact_lock(hashtextextended(me::text,0));
 select household into h from public.house_members where user_id=me;
 if command='create' and h is null then
   insert into public.households(owner_id) values(me) returning id into h;
   insert into public.house_members(user_id,household) values(me,h);
 elsif command='join' and h is null then
   select household into h from public.house_invites where token=arg;
   if h is null then raise exception 'invite expired'; end if;
   perform from public.households where id=h for update;
   delete from public.house_invites where token=arg and expires>clock_timestamp();
   if not found then raise exception 'invite expired'; end if;
   insert into public.house_members(user_id,household) values(me,h);
 elsif command='delete' and h is null then
   delete from auth.users where id=me;
   return '{}'::jsonb;
 end if;
 if h is null or (command not in ('status','join','create') and h is distinct from house)
 then return '{}'::jsonb; end if;
 select owner_id,revision into owner,n from public.households where id=h for update;
 if owner is null or not exists(select from public.house_members where household=h and user_id=me)
 then return '{}'::jsonb; end if;
 if command='invite' and me=owner then
   delete from public.house_invites where household=h;
   insert into public.house_invites(household) values(h) returning token into invite;
 elsif command='remove' and me=owner and arg<>me then
   delete from public.house_members where user_id=arg and household=h;
   delete from public.house_invites where household=h;
 elsif command in ('leave','delete') then
   if me=owner then
     if exists(select from public.house_members where household=h and user_id<>me)
     then raise exception 'remove members first'; end if;
     delete from public.households where id=h;
   else
     delete from public.house_members where user_id=me;
     update public.households set revision=revision where id=h;
   end if;
   if command='delete' then delete from auth.users where id=me; end if;
   return '{}'::jsonb;
 elsif command='sync' then
   if jsonb_array_length(ops)>50 or after_seq<0 or after_seq>n then raise exception 'bad batch'; end if;
   for change in select value from jsonb_array_elements(ops) loop
     if length(change::text)>1048576 or coalesce(change->>'kind','') not in
       ('list','buy','undo','stock','import','feedback') then raise exception 'bad change'; end if;
     insert into public.house_changes(household,seq,op,actor,payload)
       values(h,n+1,(change->>'id')::uuid,me,change) on conflict(household,op) do nothing;
     if found then n:=n+1; end if;
   end loop;
   update public.households set revision=n where id=h and revision<>n;
   return jsonb_build_object('house',h,'revision',n,'changes',coalesce((
     select jsonb_agg(jsonb_build_object('seq',seq,'actor',actor,'payload',payload) order by seq)
     from public.house_changes where household=h and seq>after_seq and seq<=after_seq+100
   ),'[]'::jsonb));
 elsif command not in ('status','create','join') then raise exception 'forbidden'; end if;
 if command in ('join','remove') then update public.households set revision=revision where id=h; end if;
 return jsonb_build_object('house',h,'owner',owner,'invite',invite,'members',(
   select jsonb_agg(jsonb_build_object('id',m.user_id,'name',split_part(u.email,'@',1)) order by m.joined_at)
   from public.house_members m join auth.users u on u.id=m.user_id where m.household=h));
end $$;
revoke execute on function public.grocery(text,uuid,uuid,bigint,jsonb) from public,anon;
grant execute on function public.grocery(text,uuid,uuid,bigint,jsonb) to authenticated;
commit;
