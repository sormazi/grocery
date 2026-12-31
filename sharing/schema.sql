-- Opt-in purchases and "not an item" corrections (docs/rfcs/004-opt-in-data.md).
-- Run once in its own Supabase project, never in the one that holds accounts and lists. Undo: rollback.sql.
-- Raw rows live in the sharing schema, which the API does not expose. Phones can only call the two public functions.
begin;
create schema sharing;
revoke all on schema sharing from public;
create table sharing.products (name text primary key, category text not null);
-- person is made from a secret only the phone holds, differently in each table, so the two are not linked.
create table sharing.purchases (
 person bytea not null, id uuid not null,
 product text not null references sharing.products,
 week date not null, received date not null default current_date,
 primary key(person,id));
create table sharing.corrections (
 person bytea not null, id uuid not null,
 rule text not null check (rule in ('needed','called','missing','proposed','requested','named','claimed')),
 words text check (words ~ '^[a-z]+([ ''-][a-z]+){0,4}$' and length(words)<=40),
 week date not null, received date not null default current_date,
 primary key(person,id));
alter table sharing.products enable row level security;
alter table sharing.purchases enable row level security;
alter table sharing.corrections enable row level security;
-- Counts only, for the daily limit of the whole project.
create table sharing.days (day date primary key, purchases int not null, corrections int not null);
alter table sharing.days enable row level security;
-- Ids that asked to be deleted, for two days, so a request that was still on its way is not stored afterwards.
create table sharing.forgotten (person bytea primary key, day date not null default current_date);
alter table sharing.forgotten enable row level security;
-- How often a product is usually bought: the middle of each person's middle gap, for 20 people or more.
-- Without the 12 weeks only fast buyers would count at first. A gap longer than half of that cannot be measured fairly.
create view sharing.usual as
 with people as (select person from sharing.purchases group by person having max(week)-min(week)>=84),
 weeks as (select distinct person,product,week from sharing.purchases join people using(person)),
 gaps as (select person,product,(week-lag(week) over (partition by person,product order by week)) as days from weeks),
 typical as (select person,product,percentile_cont(0.5) within group (order by days) as days
  from gaps where days is not null group by person,product having count(*)>=2)
 select product,round(percentile_cont(0.5) within group (order by days))::int as days,count(*) as people
 from typical group by product having count(*)>=20 and percentile_cont(0.5) within group (order by days)<=42;
-- A phrase shows only once five people have sent it.
create view sharing.wrong_words as
 select words,rule,count(distinct person) as people from sharing.corrections
 where words is not null group by words,rule having count(distinct person)>=5;
-- Which rule is reported most. Not which fails most: how often each was right is unknown.
create view sharing.wrong_rules as
 select week,rule,count(*) as corrections from sharing.corrections group by week,rule;
create function sharing.expire() returns void language sql set search_path='' as $$
 delete from sharing.purchases where week<date_trunc('week',current_date-interval '24 months')::date;
 delete from sharing.corrections where received<=current_date-90;
 delete from sharing.days where day<current_date-90;
 delete from sharing.forgotten where day<current_date-1;
$$;
create function sharing.person(secret text,kind text) returns bytea language plpgsql immutable set search_path='' as $$
begin
 if secret is null or secret !~ '^[0-9a-f]{64}$' then raise exception 'bad secret'; end if;
 return sha256(convert_to(kind||':'||secret,'UTF8'));
end $$;
create function public.share(secret text,purchases jsonb default '[]',corrections jsonb default '[]') returns void
language plpgsql security definer set search_path='' as $$
declare buyer bytea := sharing.person(secret,'purchases'); fixer bytea := sharing.person(secret,'corrections');
begin
 if jsonb_typeof(share.purchases) is distinct from 'array' or jsonb_typeof(share.corrections) is distinct from 'array'
  or jsonb_array_length(share.purchases)>200 or jsonb_array_length(share.corrections)>50
  -- Rows written together carry the same transaction number, which would link words to purchases.
  or jsonb_array_length(share.purchases)>0 and jsonb_array_length(share.corrections)>0 then raise exception 'bad batch'; end if;
 perform pg_advisory_xact_lock(hashtextextended(encode(buyer,'hex'),0));
 if exists(select from sharing.forgotten f where f.person=buyer) then raise exception 'forgotten'; end if;
 -- One phone's requests run one after the other. A refused call stores nothing, this count included.
 insert into sharing.days as d(day,purchases,corrections)
  values(current_date,jsonb_array_length(share.purchases),jsonb_array_length(share.corrections))
  on conflict(day) do update set purchases=d.purchases+excluded.purchases,corrections=d.corrections+excluded.corrections;
 if (select count(*) from sharing.purchases p where p.person=buyer and p.received=current_date)+jsonb_array_length(share.purchases)>1000
  or (select count(*) from sharing.corrections c where c.person=fixer and c.received=current_date)+jsonb_array_length(share.corrections)>100
  or exists(select from sharing.days d where d.day=current_date and (d.purchases>50000 or d.corrections>5000))
 then raise exception 'try later'; end if;
 -- Unknown products are dropped, so a changed app cannot store free text here.
 insert into sharing.purchases(person,id,product,week)
  select buyer,(r->>'id')::uuid,k.name,date_trunc('week',(r->>'week')::date)::date
  from jsonb_array_elements(share.purchases) r join sharing.products k on k.name=r->>'product'
  where (r->>'week')::date<=current_date+1 and (r->>'week')::date>=current_date-interval '24 months'
  on conflict do nothing;
 -- Words that are not a short plain phrase are left out, and the rule still counts.
 insert into sharing.corrections(person,id,rule,words,week)
  select fixer,(r->>'id')::uuid,r->>'rule',
   case when r->>'words' ~ '^[a-z]+([ ''-][a-z]+){0,4}$' and length(r->>'words')<=40 then r->>'words' end,
   date_trunc('week',(r->>'week')::date)::date
  from jsonb_array_elements(share.corrections) r
  where r->>'rule' in ('needed','called','missing','proposed','requested','named','claimed')
   and (r->>'week')::date between current_date-90 and current_date+1
  on conflict do nothing;
end $$;
create function public.forget(secret text) returns void language plpgsql security definer set search_path='' as $$
declare buyer bytea := sharing.person(secret,'purchases'); fixer bytea := sharing.person(secret,'corrections');
begin
 perform pg_advisory_xact_lock(hashtextextended(encode(buyer,'hex'),0));
 delete from sharing.purchases p where p.person=buyer;
 delete from sharing.corrections c where c.person=fixer;
 -- Made-up ids cannot fill the database. Past this many, deleting still works.
 if (select count(*) from sharing.forgotten)<100000 then
  insert into sharing.forgotten(person) values(buyer) on conflict do nothing;
 end if;
end $$;
revoke all on all tables in schema sharing from public,anon,authenticated;
revoke all on all functions in schema sharing from public,anon,authenticated;
revoke all on function public.share(text,jsonb,jsonb),public.forget(text) from public,anon,authenticated;
grant execute on function public.share(text,jsonb,jsonb),public.forget(text) to anon;
commit;
