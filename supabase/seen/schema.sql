-- How far each member has seen a shared list, so the app can say "seen". Run after group/schema.sql.
begin;
create table public.house_seen (
 household uuid not null,
 user_id uuid not null,
 seq bigint not null default 0,
 sharing boolean not null default true,
 primary key(household,user_id),
 -- Forgotten when the member leaves, or the list or account is deleted.
 foreign key(user_id,household) references public.house_members(user_id,household) on delete cascade
);
alter table public.house_seen enable row level security;
revoke all on public.house_seen from public,anon,authenticated;

/* Records that the caller saw every change up to upto, and returns how far the other members got.
   Works both ways: someone who stops sharing leaves no trace here and learns nothing about others.
   The others are only told that they don't share, so they are not waited for. */
create function public.list_seen(house uuid,upto bigint default 0,share boolean default null) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 me uuid := auth.uid();
 latest bigint;
 mine public.house_seen;
begin
 if me is null then raise exception 'unauthorized'; end if;
 -- Held until the end, so leaving at the same moment waits instead of failing this.
 perform from public.house_members where household=house and user_id=me for key share;
 if not found then return '{}'::jsonb; end if;
 select revision into latest from public.households where id=house;
 insert into public.house_seen as s(household,user_id,seq,sharing)
   values(house,me,case when share is false then 0 else least(greatest(coalesce(upto,0),0),latest) end,coalesce(share,true))
   on conflict(household,user_id) do update set sharing=coalesce(share,s.sharing),
     seq=case when coalesce(share,s.sharing) then greatest(s.seq,excluded.seq) else 0 end
   returning * into mine;
 if not mine.sharing then return '{"sharing":false}'::jsonb; end if;
 return jsonb_build_object('sharing',true,'others',coalesce((
   select jsonb_agg(jsonb_build_object('id',m.user_id,'seq',coalesce(s.seq,0),'sharing',coalesce(s.sharing,true)) order by m.joined_at,m.user_id)
   from public.house_members m left join public.house_seen s on s.household=m.household and s.user_id=m.user_id
   where m.household=house and m.user_id<>me),'[]'::jsonb));
end $$;
revoke execute on function public.list_seen(uuid,bigint,boolean) from public,anon;
grant execute on function public.list_seen(uuid,bigint,boolean) to authenticated;
commit;
