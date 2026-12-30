# Invite Worker: browser guests, invite cards, policy pages

- A deploy also publishes whatever `policy.mjs` says. Compare it with the live page first, and update `POLICY_DATE` when the text changed.
- A guest has no account. The link is the only secret, so never log it, put it in a title, or send it to another host. Keep the content security policy as strict as it is.
- The browser shows what the SQL replay returns. It never interprets the journal itself.
- `policy.mjs` is a public promise. Change it before the behavior it describes, and only with Avi's yes. See `PRIVACY.md`.
- The operator's name and email are Worker secrets. They are never in this repository.
- The app fingerprint here must match the one in `relay/`, `stores/` and `supabase/functions/gmail/`.
- Test: `node --test invites/worker.test.mjs`. Check the page at 320 px and with a screen reader label on every control.
