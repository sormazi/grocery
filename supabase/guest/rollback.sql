-- Browser links go back to showing only the code. Items people already checked stay checked.
begin;
drop function if exists public.grocery_guest(uuid,bigint,text,boolean,uuid);
drop function if exists public.grocery_items(uuid);
drop index if exists public.house_changes_guest;
commit;
