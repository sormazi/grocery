# Supabase

- All live SQL so far was applied by hand, so `migrations/` does not describe the live database. **Supabase's GitHub app tries to apply `migrations/` on every push to `main`.** It fails today because the histories differ, and that failure is the only thing stopping it. Add no migration and repair no history until step 1 in RFC 001, section 3.2 is done.
- Order on an empty database: `migrations/*` in name order, `guest/`, `group/`, `invite/`, `seen/`, `backup/`, `functions/gmail/schema.sql`. Undo in reverse.
- `group/schema.sql` replaces all of `grocery_v2` and `grocery_guest`. Editing the older copies changes nothing.
- Every table: row level security on, all grants revoked, reached only through `security definer` functions with `set search_path=''`. Every function: revoke from `public` first, then grant to the role that needs it.
- `actor` is the signed-in user, or the all-zero id for a browser guest. Never take it from the request body.
- Ship the server before the app that needs it. Every schema file has a rollback, tested by applying schema, rollback, schema.
- Functions log which step failed, never names, items, emails or tokens.
- Tests run on PGlite: `node --test supabase/tests/*.cjs`. PGlite is not the live project, so say what still needs staging.
