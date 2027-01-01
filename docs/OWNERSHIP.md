# Ownership

Seven roles. The owner writes the code in their area and answers for it. Everyone else asks.

| Role | Who | Owns the outcome |
|---|---|---|
| **CEO** | Avi | Taste, the `UX.md` bar, phone sign-off, privacy promises, secrets, spending, priorities, merge, deploy, publish |
| **A1 Architect** | Claude Code | Contracts, replays, database design, encryption design, RFCs and ADRs, changes that cross areas |
| **A2 Product** | Agent 2 | What people see and do, on Android and in the browser |
| **A3 Platform** | Agent 3 | CI, environments, servers, releases, Play, cost and abuse limits |
| **A4 Quality, then iOS** | Agent 4 | Independent proof that it works, old apps included. Later the iPhone app |
| **A5 Review** | Agent 5 | First review of what A1 and A2 write, the emulator, the branch for test apps, and `PlanReminders.kt` |
| **A6 Second review** | Agent 6 | First review of what A3, A4, A5 and A7 write, screen checks, and `tools/`. Repairs to the checks when A3 or A1 lends the files |
| **A7 Features** | Agent 7 | One planned feature at a time, in new files, from an accepted RFC. Now: planning a meal (RFC 006) |

## By path
Android paths are inside `Android/app/src/main/java/app/grocerylist/local/`.

| Path | Owner | Reviewer |
|---|---|---|
| `GroceryScreen.kt`, `GroceryActivity.kt`, `ListUi.kt`, `*Screen.kt`, `Onboarding.kt`, `Motion.kt`, `Restock.kt`, `Rooms.kt` | A2 | A5 |
| `Plan.kt`, `PlanDraft.kt`, `PlanScreen.kt` | A7 | A6, and A1 for the contract |
| `PlanReminders.kt` | A5 | A6, and A1 for the sync |
| `Chat*.kt` (chat reading, chat lists, claiming) | A2 | A1 when saved rows change, otherwise A5 |
| `Reminders.kt`, `Nearby.kt`, `StoreFinder.kt`, `Voice.kt`, `RelayStores.kt` | A2 | A3 |
| `HouseLog.kt`, `Household.kt`, `HouseApi.kt`, `Memory.kt`, `GroceryData.kt`, `Inventory.kt`, `ListContract.kt` | **A1** | A5 |
| `Backup.kt`, `Cloud.kt`, `SharedCopies.kt`, `PrivateLists.kt`, `GmailSignIn.kt`, `Seen.kt`, `Push.kt` | **A1** | A5 |
| `Android/**/*.gradle`, `AndroidManifest.xml`, `gradle/` | A3 | A1 for a new permission or dependency |
| `Android/app/src/test/` | Whoever owns the tested file. Compatibility and screenshot suites: A4 | A1 for `HouseTest`, `BackupTest` |
| `supabase/**/*.sql` | **A1** | A3 |
| `supabase/functions/`, `supabase/config.toml`, `supabase/migrations/` | A3 | **A1** |
| `supabase/tests/journals.json` | **A1** | A5 |
| `supabase/tests/` other | A4 | A1 |
| `invites/page.mjs`, `card.mjs`, `font.mjs` | A2 | A5 |
| `invites/worker.mjs`, `wrangler.jsonc` | A3 | A1 |
| `invites/policy.mjs`, `PRIVACY.md` | A3 drafts | **Avi** |
| `relay/`, `stores/`, `sharing/` | A3 | A1 |
| `iOS/` | A4 | A1 for sync, A2 for `UX.md` |
| `UX.md` | **Avi** | |
| `AGENTS.md`, `*/CLAUDE.md`, `docs/adrs/`, `docs/rfcs/` | **A1** | Avi |
| `.github/`, `docs/PLAYBOOK.md`, release notes | A3 | A1 |
| `tools/` | A6 | A5 |
| `Flags.kt`, `invites/flags.json` | A3 | A1 |

## Who reviews first
A5 reviews what A1 and A2 write. A6 reviews everyone else, A5 included. A5 reviews A6's own changes. Either takes over when the other is busy, and never for its own work. A1 reviews only what is listed under "A1 must review".

## A1 must review
A1 replies within one working session. No reply means escalate to Avi, never merge anyway.

- Anything listed under "Contracts" in `AGENTS.md`.
- A new table, function, grant, journal `action`, or stored field.
- Authentication, invites, encryption, signing certificates.
- A new permission, dependency, server or outside company.
- A change across three or more owners' areas.

A1's own changes to contracts are reviewed by A4, who did not design them.

## Avi must approve, in writing, each time
Merge · deploy · live SQL · publish · new company or data · policy text · spending or a raised limit · a `UX.md` change · removing a feature.

## What GitHub can enforce today
Every agent works through one GitHub account, `sormazi`. GitHub does not let an account approve its own pull request, so a required approval would block every merge, and `CODEOWNERS` cannot tell the agents apart.

Until each agent has its own GitHub identity, the rule is kept this way:
1. Branch protection requires the CI checks and resolved conversations, not an approval.
2. The reviewer posts one comment: `Review: A4 · <commit> · pass` or `changes needed`, with what they ran.
3. A3's CI check `review-recorded` looks for that comment on the newest commit. This proves that a review was recorded, not who wrote it.
4. Avi merges. That is the real gate.
