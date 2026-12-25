begin;
lock table public.house_members,public.households in access exclusive mode;
do $$ begin
 if exists(select user_id from public.house_members group by user_id having count(*)>1)
 or exists(select from public.households where name<>'shared list' or temporary) then raise exception 'restore snapshot or roll forward to retain list data'; end if;
end $$;
drop function public.grocery_v2(text,uuid,uuid,bigint,jsonb,jsonb);
alter table public.house_members drop constraint house_members_pkey, add primary key(user_id);
drop index public.households_owner;
alter table public.households drop column name,drop column temporary;
create or replace function public.grocery(command text, house uuid default null, arg uuid default null,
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
