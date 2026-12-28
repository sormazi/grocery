-- Invites keep working and go back to saying "a shared list". Run before group/rollback.sql.
begin;
drop function public.invite_from(uuid,text);
drop function public.invite_card(uuid);
alter table public.house_invites drop column sender;
commit;
