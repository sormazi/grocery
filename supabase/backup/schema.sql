-- Online copies of one person's lists and saved stores. Kept out of migrations/ on purpose: see README.md in this folder.
begin;
create table public.backups (
 id uuid primary key default gen_random_uuid(),
 user_id uuid not null references auth.users on delete cascade,
 device uuid not null,
 day date not null,
 saved_at timestamptz not null,
 content bytea not null check (length(content) between 1 and 2097152),
 unique(user_id, device, day)
);
-- The content is already compressed or encrypted.
alter table public.backups alter column content set storage external;
alter table public.backups enable row level security;
-- No policies and no grants: the functions below are the only way in.
revoke all on public.backups from public, anon, authenticated;

create function public.save_backup(device uuid, content text, replace_all boolean default false) returns jsonb
language plpgsql security definer set search_path='' as $$
#variable_conflict use_column
declare
 me uuid := auth.uid();
 at timestamptz := clock_timestamp();
begin
 if me is null then raise exception 'unauthorized'; end if;
 if save_backup.device is null or save_backup.content is null or length(save_backup.content) > 2900000 then raise exception 'bad backup'; end if;
 perform pg_advisory_xact_lock(hashtextextended(me::text,0));
 -- Used after erasing history or changing the phrase, when older copies must not outlive the change.
 if replace_all then delete from public.backups b where b.user_id=me; end if;
 insert into public.backups(user_id,device,day,saved_at,content)
   values(me,save_backup.device,(at at time zone 'utc')::date,at,decode(save_backup.content,'base64'))
   on conflict(user_id,device,day) do update set saved_at=excluded.saved_at, content=excluded.content;
 -- Three days for each of the three phones that saved last, so an empty new phone cannot push out the old one's copy.
 delete from public.backups b using (
   select c.id, row_number() over (partition by c.device order by c.day desc) as nth_day,
     dense_rank() over (order by c.latest desc, c.device) as nth_device
   from (select x.id, x.device, x.day, max(x.saved_at) over (partition by x.device) as latest
     from public.backups x where x.user_id=me) c) old
   where b.id=old.id and (old.nth_day>3 or old.nth_device>3);
 return jsonb_build_object('saved_ms',floor(extract(epoch from at)*1000)::bigint);
end $$;

create function public.list_backups() returns jsonb
language plpgsql stable security definer set search_path='' as $$
begin
 if auth.uid() is null then raise exception 'unauthorized'; end if;
 return jsonb_build_object('copies',coalesce((
   select jsonb_agg(jsonb_build_object('id',id,'device',device,'saved_ms',floor(extract(epoch from saved_at)*1000)::bigint)
     order by saved_at desc) from public.backups where user_id=auth.uid()),'[]'::jsonb));
end $$;

create function public.read_backup(copy uuid) returns jsonb
language plpgsql stable security definer set search_path='' as $$
begin
 if auth.uid() is null then raise exception 'unauthorized'; end if;
 return coalesce((select jsonb_build_object('content',translate(encode(content,'base64'),E'\n',''))
   from public.backups where id=copy and user_id=auth.uid()),'{}'::jsonb);
end $$;

create function public.delete_backups() returns jsonb
language plpgsql security definer set search_path='' as $$
begin
 if auth.uid() is null then raise exception 'unauthorized'; end if;
 perform pg_advisory_xact_lock(hashtextextended(auth.uid()::text,0));
 delete from public.backups where user_id=auth.uid();
 return '{}'::jsonb;
end $$;

revoke execute on function public.save_backup(uuid,text,boolean), public.list_backups(), public.read_backup(uuid), public.delete_backups() from public, anon;
grant execute on function public.save_backup(uuid,text,boolean), public.list_backups(), public.read_backup(uuid), public.delete_backups() to authenticated;
commit;
