-- The invite card: who sent a group link, the list's name and how busy it is, for whoever holds the link.
-- Run after group/schema.sql. Everything from before keeps working without it, and with it.
begin;
-- Null until the owner has seen that the invite shows a name. Empty when they left it out.
alter table public.house_invites add column sender text
 check(length(sender)<=24 and sender !~ '[[:cntrl:]/:@<>]');

/* Null means the link has ended. house is only there for someone signed in who is already on the list. */
create function public.invite_card(link uuid) returns jsonb
language sql stable security definer set search_path='' as $$
 select jsonb_strip_nulls(jsonb_build_object('name',l.name,'from',i.sender,'group',i.for_group,
  'people',(select count(*) from public.house_members m where m.household=l.id),
  'left',(select count(*) from jsonb_array_elements(public.grocery_items(l.id)) t where not (t->>'done')::boolean),
  'house',(select m.household from public.house_members m where m.household=l.id and m.user_id=auth.uid())))
 from public.house_invites i join public.households l on l.id=i.household
 where i.token=link and i.expires>clock_timestamp()
$$;
revoke execute on function public.invite_card(uuid) from public;
grant execute on function public.invite_card(uuid) to anon,authenticated;

/* The name on the group link of a list the caller owns. */
create function public.invite_from(house uuid,sender text) returns void
language sql security definer set search_path='' as $$
 update public.house_invites i set sender=btrim(invite_from.sender)
 where i.household=invite_from.house and i.for_group
  and exists(select from public.households l where l.id=i.household and l.owner_id=auth.uid())
$$;
revoke execute on function public.invite_from(uuid,text) from public;
revoke execute on function public.invite_from(uuid,text) from anon;
grant execute on function public.invite_from(uuid,text) to authenticated;
commit;
