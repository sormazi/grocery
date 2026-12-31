-- Removes everything schema.sql made, with all collected rows. Unschedule the pg_cron job first.
begin;
drop function if exists public.share(text,jsonb,jsonb);
drop function if exists public.forget(text);
drop schema if exists sharing cascade;
commit;
