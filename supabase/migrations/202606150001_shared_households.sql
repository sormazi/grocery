create extension if not exists pgcrypto with schema extensions;

create table public.households (
    id uuid primary key default gen_random_uuid(),
    name text not null check (length(btrim(name)) between 1 and 80),
    owner_id uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now()
);

create table public.household_members (
    household_id uuid not null references public.households(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    role text not null check (role in ('owner', 'member')),
    joined_at timestamptz not null default now(),
    primary key (household_id, user_id)
);

create unique index one_household_per_member on public.household_members(user_id);

create table public.household_invites (
    id uuid primary key default gen_random_uuid(),
    household_id uuid not null references public.households(id) on delete cascade,
    token_hash bytea not null unique,
    created_by uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    used_at timestamptz,
    revoked_at timestamptz
);

create table public.shared_list_items (
    id uuid primary key,
    household_id uuid not null references public.households(id) on delete cascade,
    name text not null,
    checked boolean not null default false,
    position integer not null default 0,
    updated_at timestamptz not null,
    updated_by uuid not null references auth.users(id) on delete cascade,
    deleted_at timestamptz
);
create index shared_list_household_updated on public.shared_list_items(household_id, updated_at);

create table public.shared_inventory_items (
    id uuid primary key,
    household_id uuid not null references public.households(id) on delete cascade,
    name text not null,
    sku text,
    quantity numeric,
    room text not null default 'other',
    level text not null default 'have' check (level in ('have', 'low', 'out')),
    updated_at timestamptz not null,
    updated_by uuid not null references auth.users(id) on delete cascade,
    deleted_at timestamptz
);
create index shared_inventory_household_updated on public.shared_inventory_items(household_id, updated_at);

create table public.shared_trips (
    id uuid primary key,
    household_id uuid not null references public.households(id) on delete cascade,
    created_at timestamptz not null,
    created_by uuid not null references auth.users(id) on delete cascade,
    unique (household_id, id)
);

create table public.shared_purchases (
    id uuid primary key,
    household_id uuid not null references public.households(id) on delete cascade,
    trip_id uuid not null,
    item_id uuid not null,
    name text not null,
    sku text,
    quantity numeric,
    unit_price numeric,
    currency text,
    retailer text,
    receipt_reference text,
    purchased_at timestamptz not null,
    updated_by uuid not null references auth.users(id) on delete cascade,
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    unique (household_id, trip_id, item_id),
    foreign key (household_id, trip_id) references public.shared_trips(household_id, id) on delete cascade
);
create index shared_purchases_household_date on public.shared_purchases(household_id, purchased_at);

create table public.applied_household_changes (
    id uuid primary key,
    household_id uuid not null references public.households(id) on delete cascade,
    applied_at timestamptz not null default now()
);

create or replace function public.is_household_member(p_household_id uuid)
returns boolean language sql stable security definer set search_path = public, pg_temp as $$
    select exists (
        select 1 from public.household_members m
        where m.household_id = p_household_id and m.user_id = auth.uid()
    );
$$;
revoke all on function public.is_household_member(uuid) from public, anon, authenticated;
grant execute on function public.is_household_member(uuid) to authenticated;

create or replace function public.create_household(p_name text)
returns uuid language plpgsql security definer set search_path = public, pg_temp as $$
declare
    v_id uuid;
begin
    if auth.uid() is null then raise exception 'authentication required' using errcode = '42501'; end if;
    if length(btrim(p_name)) not between 1 and 80 then raise exception 'invalid household name'; end if;
    insert into public.households(name, owner_id) values (btrim(p_name), auth.uid()) returning id into v_id;
    insert into public.household_members(household_id, user_id, role) values (v_id, auth.uid(), 'owner');
    return v_id;
end;
$$;
revoke all on function public.create_household(text) from public, anon, authenticated;
grant execute on function public.create_household(text) to authenticated;

create or replace function public.create_household_invite(p_household_id uuid)
returns table(token text, expires_at timestamptz)
language plpgsql security definer set search_path = public, pg_temp as $$
declare
    v_token text := encode(extensions.gen_random_bytes(32), 'hex');
    v_expires timestamptz := now() + interval '7 days';
begin
    if not exists (
        select 1 from public.household_members
        where household_id = p_household_id and user_id = auth.uid() and role = 'owner'
    ) then raise exception 'household owner required' using errcode = '42501'; end if;
    insert into public.household_invites(household_id, token_hash, created_by, expires_at)
    values (p_household_id, extensions.digest(v_token, 'sha256'), auth.uid(), v_expires);
    return query select v_token, v_expires;
end;
$$;
revoke all on function public.create_household_invite(uuid) from public, anon, authenticated;
grant execute on function public.create_household_invite(uuid) to authenticated;

create or replace function public.join_household(p_token text)
returns uuid language plpgsql security definer set search_path = public, pg_temp as $$
declare
    v_invite public.household_invites%rowtype;
begin
    if auth.uid() is null then raise exception 'authentication required' using errcode = '42501'; end if;
    if p_token is null or length(p_token) < 32 then raise exception 'invalid invite'; end if;
    select * into v_invite from public.household_invites
    where token_hash = extensions.digest(p_token, 'sha256') for update;
    if not found or v_invite.revoked_at is not null or v_invite.used_at is not null or v_invite.expires_at <= now()
        then raise exception 'invite is invalid, expired, or already used'; end if;
    if exists (select 1 from public.household_members where user_id = auth.uid() and household_id <> v_invite.household_id) then
        raise exception 'leave your current household before joining another';
    end if;
    insert into public.household_members(household_id, user_id, role)
    values (v_invite.household_id, auth.uid(), 'member') on conflict (household_id, user_id) do nothing;
    update public.household_invites set used_at = now() where id = v_invite.id;
    return v_invite.household_id;
end;
$$;
revoke all on function public.join_household(text) from public, anon, authenticated;
grant execute on function public.join_household(text) to authenticated;

create or replace function public.leave_household(p_household_id uuid)
returns void language plpgsql security definer set search_path = public, pg_temp as $$
begin
    delete from public.household_members
    where household_id = p_household_id and user_id = auth.uid() and role = 'member';
    if not found then raise exception 'only a member can leave; owners must delete or transfer the household'; end if;
end;
$$;
revoke all on function public.leave_household(uuid) from public, anon, authenticated;
grant execute on function public.leave_household(uuid) to authenticated;

create or replace function public.remove_household_member(p_household_id uuid, p_user_id uuid)
returns void language plpgsql security definer set search_path = public, pg_temp as $$
begin
    if not exists (
        select 1 from public.household_members
        where household_id = p_household_id and user_id = auth.uid() and role = 'owner'
    ) then raise exception 'household owner required' using errcode = '42501'; end if;
    delete from public.household_members
    where household_id = p_household_id and user_id = p_user_id and role = 'member';
    if not found then raise exception 'member not found'; end if;
end;
$$;
revoke all on function public.remove_household_member(uuid, uuid) from public, anon, authenticated;
grant execute on function public.remove_household_member(uuid, uuid) to authenticated;

create or replace function public.transfer_household_ownership(p_household_id uuid, p_user_id uuid)
returns void language plpgsql security definer set search_path = public, pg_temp as $$
begin
    if not exists (
        select 1 from public.household_members
        where household_id = p_household_id and user_id = auth.uid() and role = 'owner'
    ) then raise exception 'household owner required' using errcode = '42501'; end if;
    if not exists (
        select 1 from public.household_members
        where household_id = p_household_id and user_id = p_user_id and role = 'member'
    ) then raise exception 'new owner must be a household member'; end if;
    update public.household_members set role = 'member'
        where household_id = p_household_id and user_id = auth.uid();
    update public.household_members set role = 'owner'
        where household_id = p_household_id and user_id = p_user_id;
    update public.households set owner_id = p_user_id where id = p_household_id;
end;
$$;
revoke all on function public.transfer_household_ownership(uuid, uuid) from public, anon, authenticated;
grant execute on function public.transfer_household_ownership(uuid, uuid) to authenticated;

create or replace function public.revoke_household_invite(p_household_id uuid, p_invite_id uuid)
returns void language plpgsql security definer set search_path = public, pg_temp as $$
begin
    if not exists (
        select 1 from public.household_members
        where household_id = p_household_id and user_id = auth.uid() and role = 'owner'
    ) then raise exception 'household owner required' using errcode = '42501'; end if;
    update public.household_invites set revoked_at = now()
    where id = p_invite_id and household_id = p_household_id and revoked_at is null and used_at is null;
    if not found then raise exception 'active invite not found'; end if;
end;
$$;
revoke all on function public.revoke_household_invite(uuid, uuid) from public, anon, authenticated;
grant execute on function public.revoke_household_invite(uuid, uuid) to authenticated;

create or replace function public.apply_household_changes(p_household_id uuid, p_changes jsonb)
returns integer language plpgsql security definer set search_path = public, pg_temp as $$
declare
    v_change jsonb;
    v_count integer := 0;
    v_id uuid;
    v_entity_id uuid;
    v_updated timestamptz;
    v_action text;
begin
    if not public.is_household_member(p_household_id) then
        raise exception 'household membership required' using errcode = '42501';
    end if;
    if jsonb_typeof(p_changes) <> 'array' or jsonb_array_length(p_changes) > 500 then
        raise exception 'invalid change batch';
    end if;
    for v_change in select value from jsonb_array_elements(p_changes) loop
        v_id := (v_change->>'id')::uuid;
        v_entity_id := coalesce((v_change->>'entity_id')::uuid, v_id);
        v_action := v_change->>'action';
        if exists (select 1 from public.applied_household_changes where id = v_id) then continue; end if;
        if (v_change->>'updated_by')::uuid is distinct from auth.uid() then
            raise exception 'change actor mismatch' using errcode = '42501';
        end if;
        v_updated := (v_change->>'updated_at')::timestamptz;
        if v_action in ('list_upsert', 'list_delete') then
            insert into public.shared_list_items(id, household_id, name, checked, position, updated_at, updated_by, deleted_at)
            values (v_entity_id, p_household_id, coalesce(v_change->>'name',''), coalesce((v_change->>'checked')::boolean,false),
                coalesce((v_change->>'position')::integer,0), v_updated, auth.uid(),
                case when v_action = 'list_delete' then v_updated else null end)
            on conflict (id) do update set name = excluded.name, checked = excluded.checked, position = excluded.position,
                updated_at = excluded.updated_at, updated_by = excluded.updated_by, deleted_at = excluded.deleted_at
            where shared_list_items.household_id = p_household_id
                and (excluded.updated_at, excluded.updated_by) > (shared_list_items.updated_at, shared_list_items.updated_by);
        elsif v_action in ('inventory_upsert', 'inventory_delete') then
            insert into public.shared_inventory_items(id, household_id, name, room, level, updated_at, updated_by, deleted_at)
            values (v_entity_id, p_household_id, coalesce(v_change->>'name',''), coalesce(v_change->>'room','other'),
                coalesce(v_change->>'level','have'), v_updated, auth.uid(),
                case when v_action = 'inventory_delete' then v_updated else null end)
            on conflict (id) do update set name = excluded.name, room = excluded.room, level = excluded.level,
                updated_at = excluded.updated_at, updated_by = excluded.updated_by, deleted_at = excluded.deleted_at
            where shared_inventory_items.household_id = p_household_id
                and (excluded.updated_at, excluded.updated_by) > (shared_inventory_items.updated_at, shared_inventory_items.updated_by);
        elsif v_action = 'purchase' then
            insert into public.shared_trips(id, household_id, created_at, created_by)
            values ((v_change->>'trip_id')::uuid, p_household_id, v_updated, auth.uid())
            on conflict (household_id, id) do nothing;
            insert into public.shared_purchases(id, household_id, trip_id, item_id, name, purchased_at, updated_by, updated_at)
            values (v_id, p_household_id, (v_change->>'trip_id')::uuid,
                (v_change->>'item_id')::uuid, coalesce(v_change->>'name',''), v_updated, auth.uid(), v_updated)
            on conflict (household_id, trip_id, item_id) do nothing;
        elsif v_action = 'purchase_delete' then
            update public.shared_purchases set deleted_at = v_updated, updated_at = v_updated, updated_by = auth.uid()
            where household_id = p_household_id and trip_id = (v_change->>'trip_id')::uuid
                and item_id = (v_change->>'item_id')::uuid and deleted_at is null;
        else
            raise exception 'unsupported change action';
        end if;
        insert into public.applied_household_changes(id, household_id) values (v_id, p_household_id);
        v_count := v_count + 1;
    end loop;
    return v_count;
end;
$$;
revoke all on function public.apply_household_changes(uuid, jsonb) from public, anon, authenticated;
grant execute on function public.apply_household_changes(uuid, jsonb) to authenticated;

alter table public.households enable row level security;
alter table public.household_members enable row level security;
alter table public.household_invites enable row level security;
alter table public.shared_list_items enable row level security;
alter table public.shared_inventory_items enable row level security;
alter table public.shared_trips enable row level security;
alter table public.shared_purchases enable row level security;
alter table public.applied_household_changes enable row level security;

create policy household_read_member on public.households for select to authenticated using (public.is_household_member(id));
create policy household_update_owner on public.households for update to authenticated using (owner_id = auth.uid()) with check (owner_id = auth.uid());
create policy household_member_read on public.household_members for select to authenticated using (public.is_household_member(household_id));
create policy invite_owner_read on public.household_invites for select to authenticated using (
    exists (select 1 from public.household_members m where m.household_id = household_invites.household_id
        and m.user_id = auth.uid() and m.role = 'owner')
);
create policy list_member_read on public.shared_list_items for select to authenticated using (public.is_household_member(household_id));
create policy inventory_member_read on public.shared_inventory_items for select to authenticated using (public.is_household_member(household_id));
create policy trip_member_read on public.shared_trips for select to authenticated using (public.is_household_member(household_id));
create policy purchase_member_read on public.shared_purchases for select to authenticated using (public.is_household_member(household_id));
create policy applied_member_read on public.applied_household_changes for select to authenticated using (public.is_household_member(household_id));

revoke all on public.households, public.household_members, public.household_invites, public.shared_list_items,
    public.shared_inventory_items, public.shared_trips, public.shared_purchases,
    public.applied_household_changes from anon, authenticated;
grant select, update on public.households to authenticated;
grant select on public.household_members, public.household_invites, public.shared_list_items,
    public.shared_inventory_items, public.shared_trips, public.shared_purchases,
    public.applied_household_changes to authenticated;

do $$
begin
    alter publication supabase_realtime add table public.shared_list_items;
exception when duplicate_object then null;
end $$;
do $$
begin
    alter publication supabase_realtime add table public.shared_inventory_items;
exception when duplicate_object then null;
end $$;
do $$
begin
    alter publication supabase_realtime add table public.shared_purchases;
exception when duplicate_object then null;
end $$;
do $$
begin
    alter publication supabase_realtime add table public.household_members;
exception when duplicate_object then null;
end $$;
