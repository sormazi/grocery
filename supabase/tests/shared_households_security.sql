begin;
create extension if not exists pgtap with schema extensions;
select plan(15);

select ok(
    (select count(*) = 8 and bool_and(relrowsecurity)
     from pg_class
     where oid in (
        'public.households'::regclass,
        'public.household_members'::regclass,
        'public.household_invites'::regclass,
        'public.shared_list_items'::regclass,
        'public.shared_inventory_items'::regclass,
        'public.shared_trips'::regclass,
        'public.shared_purchases'::regclass,
        'public.applied_household_changes'::regclass
     )),
    'RLS is enabled on each household and shared-data table'
);
select ok(to_regclass('public.one_household_per_member') is not null, 'a user can belong to at most one household');
select ok(to_regprocedure('public.create_household(text)') is not null, 'household creation RPC exists');
select ok(to_regprocedure('public.create_household_invite(uuid)') is not null, 'invite creation RPC exists');
select ok(to_regprocedure('public.join_household(text)') is not null, 'invite join RPC exists');
select ok(to_regprocedure('public.apply_household_changes(uuid,jsonb)') is not null, 'sync RPC exists');
select ok(not has_function_privilege('anon', 'public.apply_household_changes(uuid,jsonb)', 'EXECUTE'), 'anonymous callers cannot sync');
select ok(has_function_privilege('authenticated', 'public.apply_household_changes(uuid,jsonb)', 'EXECUTE'), 'signed-in callers can use the checked sync RPC');
select ok(not has_table_privilege('authenticated', 'public.shared_list_items', 'INSERT'), 'clients cannot directly insert shared list rows');
select ok(not has_table_privilege('authenticated', 'public.shared_list_items', 'UPDATE'), 'clients cannot directly overwrite shared list rows');
select ok(position('extensions.digest(p_token, ''sha256'')' in pg_get_functiondef('public.join_household(text)'::regprocedure)) > 0,
    'join checks a hash of the invitation token');
select ok(position('expires_at <= now()' in pg_get_functiondef('public.join_household(text)'::regprocedure)) > 0,
    'join rejects expired invitations');
select ok(position('for update' in lower(pg_get_functiondef('public.join_household(text)'::regprocedure))) > 0,
    'invite consumption is locked against concurrent joins');
select ok(position('role = ''owner''' in pg_get_functiondef('public.create_household_invite(uuid)'::regprocedure)) > 0,
    'only owners can create invitations');
select ok(position('is_household_member(p_household_id)' in pg_get_functiondef('public.apply_household_changes(uuid,jsonb)'::regprocedure)) > 0,
    'the sync RPC validates household membership server-side');

select * from finish();
rollback;
