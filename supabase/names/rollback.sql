-- Browser guests go back to just seeing and checking. Names, claims and was rows stay in the journal and are skipped.
begin;
drop function public.grocery_guest(uuid,bigint,text,boolean,uuid,text,boolean,uuid,text,boolean);
drop function public.grocery_claims(uuid);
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
