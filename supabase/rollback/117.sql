-- Removes list notifications. Lists and members are untouched. Run this before 116.sql.
begin;
drop trigger push_changes on public.households;
drop function public.push_changes(),public.push_device(text,boolean),public.push_take(uuid),public.push_forget(text);
drop table public.push_queue,public.push_devices,public.push_target;
commit;
