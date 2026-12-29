-- Forgets what everyone has seen. Apps then stop saying "seen"; nothing else changes.
begin;
drop function public.list_seen(uuid,bigint,boolean);
drop table public.house_seen;
commit;
