-- One invite link for a whole group: it works until the owner turns it off, and people in a browser can add items.
-- Run after guest/schema.sql. Apps from before this keep making links for one person and 24 hours.
begin;
alter table public.house_invites add column for_group boolean not null default false;

create or replace function public.grocery_v2(command text, house uuid default null,arg uuid default null,
 after_seq bigint default 0, ops jsonb default '[]',options jsonb default '{}') returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 me uuid := auth.uid();
 h uuid := house;
 owner uuid;
 change jsonb;
 n bigint;
 invite uuid;
 shared boolean := false;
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
     select i.for_group into shared from public.house_invites i where i.token=arg and i.expires>clock_timestamp();
     if not found then raise exception 'invite expired'; end if;
     if not shared then delete from public.house_invites where token=arg;
     elsif (select count(*) from public.house_members where household=h)>=50 then raise exception 'list full'; end if;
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
   -- The group link stays the same until it is turned off, so everyone holds one link.
   select token into invite from public.house_invites where household=h and for_group;
   if invite is null then
     delete from public.house_invites where household=h;
     insert into public.house_invites(household,for_group,expires) values(h,coalesce((options->>'group')::boolean,false),
       case when (options->>'group')::boolean then 'infinity' else now()+interval '24 hours' end) returning token into invite;
   end if;
 elsif command='uninvite' and me=owner then
   delete from public.house_invites where household=h;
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
     select jsonb_agg(jsonb_build_object('seq',seq,'actor',actor,'payload',payload,
       -- When it arrived, because a phone's clock can be wrong. Apps from before this skip it.
       'at',floor(extract(epoch from recorded_at)*1000)::bigint) order by seq)
     from public.house_changes where household=h and seq>after_seq and seq<=after_seq+100
   ),'[]'::jsonb));
 elsif command not in ('status','create','join') then raise exception 'forbidden'; end if;
 if command in ('join','remove') then update public.households set revision=revision where id=h; end if;
 return jsonb_strip_nulls(jsonb_build_object('house',h,'owner',owner,'invite',invite,
 'link',case when me=owner then exists(select from public.house_invites where household=h and for_group) end,
 'lists',coalesce((select jsonb_agg(jsonb_build_object('id',l.id,'name',l.name,'temporary',l.temporary,'owner',l.owner_id)
 order by m.joined_at,l.id) from public.house_members m join public.households l on l.id=m.household where m.user_id=me),'[]'::jsonb),
 'members',(select jsonb_agg(jsonb_build_object('id',m.user_id,'name',split_part(u.email,'@',1)) order by m.joined_at)
 from public.house_members m join auth.users u on u.id=m.user_id where m.household=h)));
end $$;

-- The invite page from before this keeps working: it leaves out the two new arguments.
drop function public.grocery_guest(uuid,bigint,text,boolean,uuid);
/* Null means the link has ended. With item, checks or unchecks it. A group link can also add an item (name), or remove one that was added from a browser. known skips the items when nothing changed. */
create function public.grocery_guest(link uuid,known bigint default -1,item text default null,checked boolean default null,change uuid default null,
 name text default null,remove boolean default false)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
 guest constant uuid := '00000000-0000-0000-0000-000000000000';
 l public.households;
 grouped boolean;
 action text;
 items jsonb;
 found_item jsonb;
begin
 select i.for_group into grouped from public.house_invites i where i.token=link and i.expires>clock_timestamp();
 if grouped is null then return null; end if;
 select h.* into l from public.house_invites i join public.households h on h.id=i.household where i.token=link;
 if l.id is null then return null; end if;
 if item is not null then
   name:=lower(regexp_replace(btrim(name,E' \t\n\r'),'\s+',' ','g'));
   action:=case when name is not null then 'add' when remove then 'delete' when checked then 'check' when not checked then 'uncheck' end;
   if action is null or change is null or name is not null and (length(name) not between 1 and 100 or name ~ '[[:cntrl:]]')
     or not grouped and action in ('add','delete') then raise exception 'bad change'; end if;
   select * into l from public.households where id=l.id for update;
   -- Turning the link off, a single-use join or removing a member ends it, so look again now that the list is locked.
   if l.id is null or not exists(select from public.house_invites i where i.token=link
     and i.household=l.id and i.expires>clock_timestamp()) then return null; end if;
   items:=public.grocery_items(l.id);
   select value into found_item from jsonb_array_elements(items) where value->>'id'=item;
   if (case action
     -- An id counts once, so a repeated request or a removed item adds nothing.
     when 'add' then not exists(select from public.house_changes c where c.household=l.id
       and c.payload @> jsonb_build_object('rows',jsonb_build_array(jsonb_build_object('id',item))))
     when 'delete' then found_item is not null and exists(select from public.house_changes c where c.household=l.id and c.actor=guest
       and c.payload @> jsonb_build_object('rows',jsonb_build_array(jsonb_build_object('id',item,'action','add'))))
     else found_item is not null and (found_item->>'done')::boolean is distinct from checked end)
   then
     if (select count(*) from public.house_changes c where c.household=l.id and c.actor=guest
       and c.recorded_at>now()-interval '24 hours')>=500 then raise exception 'too many changes'; end if;
     insert into public.house_changes(household,seq,op,actor,payload) values(l.id,l.revision+1,change,guest,
       jsonb_build_object('kind','list','id',change,'time',floor(extract(epoch from clock_timestamp())*1000)::bigint,
       'rows',jsonb_build_array(jsonb_build_object('id',item,'name',coalesce(to_jsonb(name),found_item->'name'),
         'done',case when action in ('check','uncheck') then checked else coalesce((found_item->>'done')::boolean,false) end,
         'action',action,'source','browser'))))
       on conflict(household,op) do nothing;
     if found then
       update public.households set revision=revision+1 where id=l.id returning * into l;
       items:=public.grocery_items(l.id);
     end if;
   end if;
 elsif known=l.revision then return jsonb_build_object('name',l.name,'revision',l.revision,'add',grouped);
 end if;
 return jsonb_build_object('name',l.name,'revision',l.revision,'add',grouped,'items',coalesce(items,public.grocery_items(l.id)));
end $$;
revoke execute on function public.grocery_guest(uuid,bigint,text,boolean,uuid,text,boolean) from public;
grant execute on function public.grocery_guest(uuid,bigint,text,boolean,uuid,text,boolean) to anon,authenticated;
commit;
