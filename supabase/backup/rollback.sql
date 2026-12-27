-- Deletes every online copy.
begin;
drop function public.save_backup(uuid,text,boolean), public.list_backups(), public.read_backup(uuid), public.delete_backups();
drop table public.backups;
commit;
