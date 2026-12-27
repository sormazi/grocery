-- Opt-in purchase sharing. Run once in its own Supabase project, never in the one that holds accounts and lists.
-- Raw rows live in the sharing schema, which the API does not expose. Phones can only call the two public functions.
begin;
create schema sharing;
revoke all on schema sharing from public;

create table sharing.products (
 name text primary key,
 category text not null
);
create table sharing.purchases (
 person bytea not null, -- sha256 of a random secret that only the phone holds
 id uuid not null,
 product text not null references sharing.products,
 week date not null,
 state text,
 received date not null default current_date,
 primary key(person,id)
);
create index purchases_by_week on sharing.purchases(week,product);
create table sharing.totals (
 week date not null,
 product text not null,
 place text not null,
 people bigint not null,
 purchases bigint not null,
 primary key(week,product,place)
);
alter table sharing.products enable row level security;
alter table sharing.purchases enable row level security;
alter table sharing.totals enable row level security;

-- Raw purchases older than this are deleted, and older ones are not accepted.
create function sharing.oldest() returns date language sql stable set search_path='' as
 $$select date_trunc('week',current_date-interval '24 months')::date$$;

-- Groups of fewer than 20 people never leave the raw table. 'US' is everyone, with or without a state.
create view sharing.groups as
 select week,product,case when grouping(state)=1 then 'US' else state end as place,
  count(distinct person) as people,count(*) as purchases
 from sharing.purchases
 group by grouping sets((week,product),(week,product,state))
 having count(distinct person)>=20 and (grouping(state)=1 or state is not null);
create view sharing.trends as
 select g.week,g.product,p.category,g.place,g.people,g.purchases
 from (select * from sharing.totals union all select * from sharing.groups where week>=sharing.oldest()) g
 join sharing.products p on p.name=g.product;

create function sharing.expire() returns void language plpgsql set search_path='' as $$
begin
 insert into sharing.totals(week,product,place,people,purchases)
  select week,product,place,people,purchases from sharing.groups where week<sharing.oldest()
  on conflict do nothing;
 delete from sharing.purchases where week<sharing.oldest();
end $$;

create function sharing.person(secret text) returns bytea language plpgsql immutable set search_path='' as $$
begin
 if secret is null or secret !~ '^[0-9a-f]{64}$' then raise exception 'bad secret'; end if;
 return sha256(convert_to(secret,'UTF8'));
end $$;

create function public.share_purchases(secret text,state text,purchases jsonb) returns void
language plpgsql security definer set search_path='' as $$
declare who bytea := sharing.person(secret);
begin
 if state is not null and state !~ '^[A-Z]{2}$' then raise exception 'bad state'; end if;
 if purchases is null or jsonb_typeof(purchases)<>'array' or jsonb_array_length(purchases)>200
 then raise exception 'bad batch'; end if;
 perform pg_advisory_xact_lock(hashtextextended(encode(who,'hex'),0));
 if (select count(*) from sharing.purchases p where p.person=who and p.received=current_date)>=5000
 then raise exception 'try later'; end if;
 -- Unknown products are dropped, so a changed app cannot store free text here.
 insert into sharing.purchases(person,id,product,week,state)
  select who,(r->>'id')::uuid,k.name,date_trunc('week',(r->>'week')::date)::date,share_purchases.state
  from jsonb_array_elements(share_purchases.purchases) r join sharing.products k on k.name=r->>'product'
  where (r->>'week')::date<=current_date+1 and date_trunc('week',(r->>'week')::date)::date>=sharing.oldest()
  on conflict do nothing;
end $$;

create function public.forget_purchases(secret text) returns void
language plpgsql security definer set search_path='' as $$
declare who bytea := sharing.person(secret);
begin
 perform pg_advisory_xact_lock(hashtextextended(encode(who,'hex'),0));
 delete from sharing.purchases p where p.person=who;
end $$;

revoke all on all tables in schema sharing from public,anon,authenticated;
revoke all on all functions in schema sharing from public,anon,authenticated;
revoke all on function public.share_purchases(text,text,jsonb),public.forget_purchases(text) from public,anon,authenticated;
grant execute on function public.share_purchases(text,text,jsonb),public.forget_purchases(text) to anon;
commit;
