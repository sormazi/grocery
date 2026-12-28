# Online backup setup

These files are not in `migrations/` because Supabase's GitHub integration may apply that folder to the live project on merge. Apply them by hand, once, after the owner agrees.

1. Email sign-in has to work for people outside the project team: set a custom SMTP sender under Supabase Auth (see `../SETUP.md`).
2. Run `schema.sql` in the SQL editor of the project the app signs in to. It adds one table and four functions and changes nothing that exists.
3. Build the app with `-PGROCERY_CLOUD_BACKUP=true` and the usual `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY`.
4. Before releasing to the public, publish a privacy policy that covers these backups.

`rollback.sql` removes the table with every online copy. Builds with the feature on then show an error in settings and keep working offline.

Test with `node --test supabase/tests/backup.cjs`, with @electric-sql/pglite installed.

Storage is at most nine copies of 2 MiB for each account. Free Supabase projects pause after a week without use and have no backups of their own.
