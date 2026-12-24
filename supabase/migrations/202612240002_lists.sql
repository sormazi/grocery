begin;
alter table public.households add column name text not null default 'shared list' check (length(btrim(name)) between 1 and 48),
 add column temporary boolean not null default false;
alter table public.house_members drop constraint house_members_pkey, add primary key(user_id,household);
create index households_owner on public.households(owner_id);
create function public.grocery_v2(command text, house uuid default null,arg uuid default null,
 after_seq bigint default 0, ops jsonb default '[]',options jsonb default '{}') returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 me uuid := auth.uid();
 h uuid := house;
 owner uuid;
 change jsonb;
 n bigint;
 invite uuid;
 title text := btrim(options->>'name');
begin
 if me is null or command is null then raise exception 'unauthorized'; end if;
 perform pg_advisory_xact_lock(hashtextextended(me::text,0));
 if not exists(select from auth.users where id=me) then raise exception 'unauthorized'; end if;
 if command in ('create','rename') and (title is null or length(title) not between 1 and 48 or title ~ '[[:cntrl:]]')
 then raise exception 'invalid name'; end if;
 if command='delete' then
   perform from public.households where owner_id=me order by id for update;
   if exists(select from public.households l join public.house_members m on m.household=l.id
     where l.owner_id=me and m.user_id<>me) then raise exception 'remove members first'; end if;
   delete from auth.users where id=me;
   return '{}'::jsonb;
 elsif command='create' then
   insert into public.households(owner_id,name,temporary) values(me,title,coalesce((options->>'temporary')::boolean,false)) returning id into h;
   insert into public.house_members(user_id,household) values(me,h);
 elsif command='join' then
   select household into h from public.house_invites where token=arg;
   if h is null then raise exception 'invite expired'; end if;
   perform from public.households where id=h for update;
   if not exists(select from public.house_members where user_id=me and household=h) then
     delete from public.house_invites where token=arg and expires>clock_timestamp();
     if not found then raise exception 'invite expired'; end if;
     insert into public.house_members(user_id,household) values(me,h);
   end if;
 end if;
 if h is not null then
   select owner_id,revision into owner,n from public.households l where l.id=h and exists(
     select from public.house_members m where m.user_id=me and m.household=l.id) for update;
   if owner is null or not exists(select from public.house_members where household=h and user_id=me) then
     h:=null; owner:=null;
   end if;
 end if;
 if h is null then
   if command<>'status' then return '{}'::jsonb; end if;
 elsif command='rename' and me=owner then
   update public.households set name=title where id=h;
 elsif command='invite' and me=owner then
   delete from public.house_invites where household=h;
   insert into public.house_invites(household) values(h) returning token into invite;
 elsif command='remove' and me=owner and arg<>me then
   delete from public.house_members where user_id=arg and household=h;
   delete from public.house_invites where household=h;
 elsif command='drop_list' and owner=me then
   delete from public.households where id=h;
   h:=null; owner:=null;
 elsif command='leave' and owner<>me then
   delete from public.house_members where user_id=me and household=h;
   update public.households set revision=revision where id=h;
   h:=null; owner:=null;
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
 return jsonb_strip_nulls(jsonb_build_object('house',h,'owner',owner,'invite',invite,
 'lists',coalesce((select jsonb_agg(jsonb_build_object('id',l.id,'name',l.name,'temporary',l.temporary,'owner',l.owner_id)
 order by m.joined_at,l.id) from public.house_members m join public.households l on l.id=m.household where m.user_id=me),'[]'::jsonb),
 'members',(select jsonb_agg(jsonb_build_object('id',m.user_id,'name',split_part(u.email,'@',1)) order by m.joined_at)
 from public.house_members m join auth.users u on u.id=m.user_id where m.household=h)));
end $$;
revoke execute on function public.grocery_v2(text,uuid,uuid,bigint,jsonb,jsonb) from public,anon;
grant execute on function public.grocery_v2(text,uuid,uuid,bigint,jsonb,jsonb) to authenticated;

-- Legacy clients keep the earliest membership and cannot delete additional lists.
create or replace function public.grocery(command text, house uuid default null,arg uuid default null,
 after_seq bigint default 0,ops jsonb default '[]') returns jsonb
language plpgsql security definer set search_path='' as $$
declare h uuid; me uuid:=auth.uid();
begin
 if me is null then raise exception 'unauthorized'; end if;
 perform pg_advisory_xact_lock(hashtextextended(me::text,0));
 select household into h from public.house_members where user_id=me order by joined_at, household limit 1;
 if command='status' then return public.grocery_v2('status',h); end if;
 if command in ('create','join') then
   if h is not null then return public.grocery_v2('status',h); end if;
   return public.grocery_v2(command,null,arg,0,'[]','{"name":"shared list"}');
 end if;
 if command='delete' and (select count(*) from public.house_members where user_id=me)>1 then raise exception 'upgrade required'; end if;
 if house is distinct from h then return '{}'::jsonb; end if;
 if command='leave' and exists(select from public.households where id=h and owner_id=me) then
   perform from public.households where id=h for update;
   if exists(select from public.house_members where household=h and user_id<>me) then raise exception 'remove members first'; end if;
   return public.grocery_v2('drop_list',h);
 end if;
 if command not in ('sync','remove','leave','invite','delete') then raise exception 'forbidden'; end if;
 return public.grocery_v2(command,h,arg,after_seq,ops);
end $$;
commit;
