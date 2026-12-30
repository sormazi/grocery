# Privacy policy and account deletion pages

`policy.mjs` serves `/grocery/privacy` and `/grocery/delete-account`. Google Play asks for both links. They return 404 until all three details below are set, so deploying this Worker does not publish them.

## Before publishing
- Have a privacy lawyer read the text.
- Voice: the text describes Gemini's free plan. After moving to a paid plan, say that Google does not use recordings to improve its products.
- Remove online backup from both pages if that feature is still off.
- Invite links: the text describes group links (`../supabase/group/schema.sql`). If that is undone, go back to links for one person and 24 hours.
- Invite previews and Gmail sign-in: the text describes both. If `../supabase/invite/schema.sql` or the `gmail` function is not live yet, take that part out.
- “Show seen”: the text describes it. If `../supabase/seen/schema.sql` is not live yet, take that part out.
- Purchase sharing was never switched on, so neither page describes it. The first page promises that data is never sold, not even as totals.
- If store detection moves to Google Places, say that Google receives the rounded location.
- "Within 30 days" on the deletion page is a promise. Someone has to read that inbox.

## Publishing
From `invites/`, enter each value when asked. Do not commit them: this repository is public.

    npx wrangler secret put POLICY_OPERATOR
    npx wrangler secret put POLICY_EMAIL
    npx wrangler secret put POLICY_DATE

Each command takes effect right away, and the pages appear after the last one. Then add both links in the Play Console. The app links to the policy in settings; `-PGROCERY_PRIVACY_URL` changes that address. Update POLICY_DATE whenever the text changes.

To take the pages down: `npx wrangler secret delete POLICY_DATE`.

## Deleting an account from an email
Check that the message came from the account's own address. If the person owns lists with other members, tell them those lists go too. Their online backups go with the account. Then delete the user under Authentication in the main Supabase project, and reply.
