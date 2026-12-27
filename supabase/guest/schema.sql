-- Lets a browser with an unused invite link see a shared list and check items off, without an account.
begin;
create index if not exists house_changes_guest on public.house_changes(household,recorded_at)
 where actor='00000000-0000-0000-0000-000000000000';

-- The open list, worked out from the changes the same way HouseLog.kt does. Purchases, home items and members stay out.
create function public.grocery_items(list uuid) returns jsonb
language plpgsql stable set search_path='' as $$
declare
 live jsonb := '{}';
 added jsonb;
 firsts jsonb;
 undone jsonb;
 trips jsonb := '{}';
 batch jsonb;
 item jsonb;
 change record;
 entry record;
 key text;
 label text;
begin
 select jsonb_object_agg(a.id,a.place) into firsts from (
   select distinct on (r.value->>'id') r.value->>'id' id,c.seq||':'||r.ordinality place
   from public.house_changes c,jsonb_array_elements(coalesce(c.payload->'rows','[]')) with ordinality r
   where c.household=list and c.payload->>'kind' in ('list','import') and coalesce(r.value->>'action','add')='add'
   order by r.value->>'id',c.seq,r.ordinality) a;
 select jsonb_object_agg(c.payload->>'trip',true) into undone from public.house_changes c
   where c.household=list and c.payload->>'kind'='undo' and c.payload ? 'trip';
 for change in
   select c.seq,c.actor::text actor,c.payload,c.payload->>'kind' kind
   from public.house_changes c where c.household=list and c.payload->>'kind' in ('list','import','buy','undo') order by c.seq
 loop
   if change.kind='undo' then
     batch:=trips->(change.payload->>'trip');
     if batch->>'actor'=change.actor then
       live:=live||(batch->'items');
       trips:=trips-(change.payload->>'trip');
     end if;
     continue;
   end if;
   batch:='{}';
   added:='{}';
   for entry in select r.value,r.ordinality n from jsonb_array_elements(coalesce(change.payload->'rows','[]')) with ordinality r loop
     key:=entry.value->>'id';
     item:=live->key;
     label:=lower(regexp_replace(btrim(entry.value->>'name',E' \t\n\r'),'\s+',' ','g'));
     if change.kind='buy' then
       if (item->>'done')::boolean then
         batch:=batch||jsonb_build_object(key,item);
         live:=live-key;
       end if;
     else
       case coalesce(entry.value->>'action','add')
       when 'add' then
         -- Only the first add of an id counts, so a deleted item cannot come back.
         if firsts->>key=change.seq||':'||entry.n and (change.kind='list'
           or not exists(select from jsonb_each(live||added) l where l.value->>'name'=label))
         then added:=added||jsonb_build_object(key,jsonb_build_object('name',label,
           'done',coalesce((entry.value->>'done')::boolean,false),'seq',change.seq,'n',entry.n)); end if;
       when 'delete','undo' then live:=live-key;
       when 'edit' then if item is not null then live:=jsonb_set(live,array[key,'name'],to_jsonb(label)); end if;
       when 'check','uncheck' then
         if item is not null then live:=jsonb_set(live,array[key,'done'],entry.value->'done'); end if;
       else null;
       end case;
     end if;
   end loop;
   live:=live||added;
   if change.kind='buy' and undone ? (change.payload->>'id') then
     trips:=trips||jsonb_build_object(change.payload->>'id',jsonb_build_object('actor',change.actor,'items',batch));
   end if;
 end loop;
 return coalesce((select jsonb_agg(jsonb_build_object('id',l.key,'name',l.value->'name','done',l.value->'done')
   order by (l.value->>'seq')::bigint desc,(l.value->>'n')::int) from jsonb_each(live) l),'[]'::jsonb);
end $$;

/* Null means the link has ended. With item, checks or unchecks it. known skips the items when nothing changed. */
create function public.grocery_guest(link uuid,known bigint default -1,item text default null,checked boolean default null,change uuid default null)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
 guest constant uuid := '00000000-0000-0000-0000-000000000000';
 l public.households;
 items jsonb;
 found_item jsonb;
begin
 select h.* into l from public.house_invites i join public.households h on h.id=i.household
   where i.token=link and i.expires>clock_timestamp();
 if l.id is null then return null; end if;
 if item is not null then
   if checked is null or change is null then raise exception 'bad change'; end if;
   select * into l from public.households where id=l.id for update;
   -- Joining or removing a member ends the link, so look again now that the list is locked.
   if l.id is null or not exists(select from public.house_invites i where i.token=link
     and i.household=l.id and i.expires>clock_timestamp()) then return null; end if;
   items:=public.grocery_items(l.id);
   select value into found_item from jsonb_array_elements(items) where value->>'id'=item;
   if (found_item->>'done')::boolean is distinct from checked and found_item is not null then
     if (select count(*) from public.house_changes c where c.household=l.id and c.actor=guest
       and c.recorded_at>now()-interval '24 hours')>=500 then raise exception 'too many changes'; end if;
     insert into public.house_changes(household,seq,op,actor,payload) values(l.id,l.revision+1,change,guest,
       jsonb_build_object('kind','list','id',change,'time',floor(extract(epoch from clock_timestamp())*1000)::bigint,
       'rows',jsonb_build_array(jsonb_build_object('id',item,'name',found_item->'name','done',checked,
         'action',case when checked then 'check' else 'uncheck' end,'source','browser'))))
       on conflict(household,op) do nothing;
     if found then
       update public.households set revision=revision+1 where id=l.id returning * into l;
       items:=(select jsonb_agg(case when r.value->>'id'=item then r.value||jsonb_build_object('done',checked) else r.value end
         order by r.ordinality) from jsonb_array_elements(items) with ordinality r);
     end if;
   end if;
 elsif known=l.revision then return jsonb_build_object('name',l.name,'revision',l.revision);
 end if;
 return jsonb_build_object('name',l.name,'revision',l.revision,'items',coalesce(items,public.grocery_items(l.id)));
end $$;
revoke execute on function public.grocery_items(uuid) from public,anon,authenticated;
revoke execute on function public.grocery_guest(uuid,bigint,text,boolean,uuid) from public;
grant execute on function public.grocery_guest(uuid,bigint,text,boolean,uuid) to anon,authenticated;
commit;
