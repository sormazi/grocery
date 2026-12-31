-- Names for browser guests and claims by item. Run after group/schema.sql.
-- grocery_items does not change.
begin;

-- Who holds each open item, as in RFC 003 section 3. Internal: the answer names members and guest ids,
-- so it is not granted to anon or authenticated.
create function public.grocery_claims(list uuid) returns jsonb
language plpgsql stable security definer set search_path='' as $$
declare
  guest constant uuid := '00000000-0000-0000-0000-000000000000';
  adds jsonb := '{}';
  buys jsonb := '{}';
  undone jsonb := '{}';
  states jsonb := '{}';
  out jsonb := '{}';
  change record;
  row record;
  item record;
  state jsonb;
  best jsonb;
  meta jsonb;
  holder jsonb;
  queue text[];
  seen jsonb;
  id text;
  from_id text;
  state_id text;
  guest_name text;
  i int;
begin
  -- The first add of an id carries its from and was. Later adds of the same id change nothing.
  for change in select c.seq,c.payload from public.house_changes c
    where c.household=grocery_claims.list and c.payload->>'kind' in ('list','import') order by c.seq
  loop
    for row in select r.value,r.ordinality n from jsonb_array_elements(coalesce(change.payload->'rows','[]')) with ordinality r loop
      if coalesce(row.value->>'action','add')='add' and row.value ? 'id' and not adds ? (row.value->>'id') then
        adds := adds || jsonb_build_object(row.value->>'id', jsonb_build_object(
          'from', case when jsonb_typeof(row.value->'from')='array' then row.value->'from' else '[]'::jsonb end,
          'was', case when jsonb_typeof(row.value->'was')='string' then row.value->'was' else null end));
      end if;
    end loop;
  end loop;

  -- A purchase ends claims on those ids, unless the same member undid that purchase.
  for change in select c.seq,c.actor, c.payload from public.house_changes c
    where c.household=grocery_claims.list and c.payload->>'kind' in ('buy','undo') order by c.seq
  loop
    if change.payload->>'kind'='buy' then
      if change.payload->>'id' is not null then
        buys := buys || jsonb_build_object(change.payload->>'id',change.actor::text);
      end if;
    elsif change.payload->>'trip' is not null and buys ? (change.payload->>'trip')
      and buys->>(change.payload->>'trip')=change.actor::text then
      undone := undone || jsonb_build_object(change.payload->>'trip',true);
      buys := buys - (change.payload->>'trip');
    end if;
  end loop;

  for change in select c.seq,c.actor,c.payload from public.house_changes c
    where c.household=grocery_claims.list and c.payload->>'kind' in ('list','import','buy') order by c.seq
  loop
    if change.payload->>'kind'='buy' then
      if not (undone ? coalesce(change.payload->>'id','')) then
        seen := '{}';
        queue := array[]::text[];
        for row in select r.value from jsonb_array_elements(coalesce(change.payload->'rows','[]')) r loop
          if row.value->>'id' is not null then queue := array_append(queue,row.value->>'id'); end if;
        end loop;
        i := 1;
        while i <= coalesce(array_length(queue,1),0) loop
          id := queue[i];
          i := i + 1;
          if seen ? id then continue; end if;
          seen := seen || jsonb_build_object(id,true);
          if adds ? id then
            meta := adds->id;
            if jsonb_typeof(meta->'was')='string' then queue := array_append(queue,meta->>'was'); end if;
            if jsonb_typeof(meta->'from')='array' then
              for from_id in select jsonb_array_elements_text(meta->'from') loop
                queue := array_append(queue,from_id);
              end loop;
            end if;
          end if;
        end loop;
        for row in select jsonb_object_keys(seen) key loop
          states := states || jsonb_build_object(row.key,jsonb_build_object('seq',change.seq,'n',0));
        end loop;
      end if;
    else
      for row in select r.value,r.ordinality n from jsonb_array_elements(coalesce(change.payload->'rows','[]')) with ordinality r loop
        if row.value->>'action' in ('claim','unclaim') and row.value->>'id' is not null then
          if row.value->>'action'='unclaim' then
            states := states || jsonb_build_object(row.value->>'id',jsonb_build_object('seq',change.seq,'n',row.n));
          elsif change.actor=guest then
            holder := jsonb_build_object('guest',change.payload->'guest'->>'id');
            guest_name := change.payload->'guest'->>'name';
            if guest_name is not null then holder := holder || jsonb_build_object('name',guest_name); end if;
            states := states || jsonb_build_object(row.value->>'id',
              holder || jsonb_build_object('seq',change.seq,'n',row.n));
          elsif exists(select from public.house_members m where m.household=grocery_claims.list and m.user_id=change.actor) then
            states := states || jsonb_build_object(row.value->>'id',
              jsonb_build_object('member',change.actor::text,'seq',change.seq,'n',row.n));
          end if;
        end if;
      end loop;
    end if;
  end loop;

  -- For each open item, follow its id, its from ids and every earlier id in its was chain.
  for item in select value from jsonb_array_elements(public.grocery_items(grocery_claims.list)) loop
    if item.value->>'id' is not null then
      queue := array[item.value->>'id'];
      seen := '{}';
      i := 1;
      while i <= coalesce(array_length(queue,1),0) loop
        id := queue[i];
        i := i + 1;
        if seen ? id then continue; end if;
        seen := seen || jsonb_build_object(id,true);
        if adds ? id then
          meta := adds->id;
          if jsonb_typeof(meta->'was')='string' then queue := array_append(queue,meta->>'was'); end if;
          if jsonb_typeof(meta->'from')='array' then
            for from_id in select jsonb_array_elements_text(meta->'from') loop
              queue := array_append(queue,from_id);
            end loop;
          end if;
        end if;
      end loop;
      best := null;
      for row in select jsonb_object_keys(seen) key loop
        state_id := row.key;
        if states ? state_id then
          state := states->state_id;
          if best is null or (state->>'seq')::bigint > (best->>'seq')::bigint
            or ((state->>'seq')::bigint=(best->>'seq')::bigint and (state->>'n')::int > (best->>'n')::int)
          then best := state; end if;
        end if;
      end loop;
      if best is not null then
        if best ? 'member' then
          out := out || jsonb_build_object(item.value->>'id',jsonb_build_object('member',best->>'member'));
        elsif best ? 'guest' then
          holder := jsonb_build_object('guest',best->'guest');
          if best ? 'name' then holder := holder || jsonb_build_object('name',best->>'name'); end if;
          out := out || jsonb_build_object(item.value->>'id',holder);
        end if;
      end if;
    end if;
  end loop;
  return out;
end $$;

revoke execute on function public.grocery_claims(uuid) from public,anon,authenticated;

drop function public.grocery_guest(uuid,bigint,text,boolean,uuid,text,boolean);

/* Null means the link has ended. With item, checks or unchecks it, adds or removes it, or claims or unclaims it for a guest. known skips the items when nothing changed. */
create function public.grocery_guest(link uuid,known bigint default -1,item text default null,checked boolean default null,change uuid default null,
 name text default null,remove boolean default false,person uuid default null,called text default null,claiming boolean default null)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
 guest constant uuid := '00000000-0000-0000-0000-000000000000';
 l public.households;
 grouped boolean;
 action text;
 items jsonb;
 found_item jsonb;
 claims jsonb;
 holder jsonb;
 guest_name text := called;
 guest_obj jsonb;
 answer jsonb;
begin
 select i.for_group into grouped from public.house_invites i where i.token=link and i.expires>clock_timestamp();
 if grouped is null then return null; end if;
 select h.* into l from public.house_invites i join public.households h on h.id=i.household where i.token=link;
 if l.id is null then return null; end if;
 if guest_name is not null then
   guest_name:=btrim(guest_name,E' \t\n\r');
   if length(guest_name) not between 1 and 24 or guest_name ~ '[[:cntrl:]/:@<>]' then raise exception 'bad change'; end if;
 end if;
 if item is not null then
   name:=lower(regexp_replace(btrim(name,E' \t\n\r'),'\s+',' ','g'));
   action:=case when name is not null then 'add' when remove then 'delete'
     when claiming is not null then case when claiming then 'claim' else 'unclaim' end
     when checked then 'check' when not checked then 'uncheck' end;
   if action is null or change is null or name is not null and (length(name) not between 1 and 100 or name ~ '[[:cntrl:]]')
     or not grouped and action in ('add','delete','claim','unclaim') then raise exception 'bad change'; end if;
   select * into l from public.households where id=l.id for update;
   -- Turning the link off, a single-use join or removing a member ends it, so look again now that the list is locked.
   if l.id is null or not exists(select from public.house_invites i where i.token=link
     and i.household=l.id and i.expires>clock_timestamp()) then return null; end if;
   items:=public.grocery_items(l.id);
   claims:=public.grocery_claims(l.id);
   select value into found_item from jsonb_array_elements(items) where value->>'id'=item;
   if (case action
     -- An id counts once, so a repeated request or a removed item adds nothing.
     when 'add' then not exists(select from public.house_changes c where c.household=l.id
       and c.payload @> jsonb_build_object('rows',jsonb_build_array(jsonb_build_object('id',item))))
     when 'delete' then found_item is not null and exists(select from public.house_changes c where c.household=l.id and c.actor=guest
       and c.payload @> jsonb_build_object('rows',jsonb_build_array(jsonb_build_object('id',item,'action','add'))))
     when 'claim' then found_item is not null and not (claims ? item)
     when 'unclaim' then found_item is not null and claims ? item
       and (claims->item) ? 'guest' and (claims->item->>'guest') is not distinct from person::text
     else found_item is not null and (found_item->>'done')::boolean is distinct from checked end)
   then
     if (select count(*) from public.house_changes c where c.household=l.id and c.actor=guest
       and c.recorded_at>now()-interval '24 hours')>=500 then raise exception 'too many changes'; end if;
     if person is not null or guest_name is not null then
       guest_obj:=jsonb_build_object('id',person);
       if guest_name is not null then guest_obj:=guest_obj || jsonb_build_object('name',guest_name); end if;
       guest_obj:=jsonb_strip_nulls(guest_obj);
     end if;
     answer:=jsonb_build_object('kind','list','id',change,'time',floor(extract(epoch from clock_timestamp())*1000)::bigint,
       'rows',jsonb_build_array(jsonb_build_object('id',item,'name',coalesce(to_jsonb(name),found_item->'name'),
         'done',case when action in ('check','uncheck') then checked else coalesce((found_item->>'done')::boolean,false) end,
         'action',action,'source','browser')));
     if guest_obj is not null then answer:=answer || jsonb_build_object('guest',guest_obj); end if;
     insert into public.house_changes(household,seq,op,actor,payload) values(l.id,l.revision+1,change,guest,answer)
       on conflict(household,op) do nothing;
     if found then
       update public.households set revision=revision+1 where id=l.id returning * into l;
       items:=public.grocery_items(l.id);
       claims:=public.grocery_claims(l.id);
     end if;
   end if;
 elsif known=l.revision then return jsonb_build_object('name',l.name,'revision',l.revision,'add',grouped);
 end if;
 items:=coalesce(items,public.grocery_items(l.id));
 claims:=coalesce(claims,public.grocery_claims(l.id));
 select coalesce(jsonb_agg(case when claims ? (t.value->>'id') then
     t.value || jsonb_build_object('by',case
       when claims->(t.value->>'id') ? 'member' then jsonb_build_object('member',true)
       when person is not null and (claims->(t.value->>'id')->>'guest') is not distinct from person::text
         then jsonb_build_object('you',true)
       when coalesce(claims->(t.value->>'id')->>'name','')<>'' then jsonb_build_object('name',claims->(t.value->>'id')->>'name')
       else jsonb_build_object('member',true) end)
   else t.value end order by t.ordinality),'[]'::jsonb)
 into items from jsonb_array_elements(items) with ordinality t(value,ordinality);
 return jsonb_build_object('name',l.name,'revision',l.revision,'add',grouped,'items',items);
end $$;
revoke execute on function public.grocery_guest(uuid,bigint,text,boolean,uuid,text,boolean,uuid,text,boolean) from public;
grant execute on function public.grocery_guest(uuid,bigint,text,boolean,uuid,text,boolean,uuid,text,boolean) to anon,authenticated;
commit;
