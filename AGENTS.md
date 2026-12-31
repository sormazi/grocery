# Grocery: rules for every agent

Android app (Kotlin/Compose), a browser guest page, three Cloudflare Workers, one Supabase project. The repository is public.
Read this first. Then read only the scoped file for the directory you touch. `UX.md` governs anything a person sees.

| You touch | Read |
|---|---|
| `Android/` | `Android/CLAUDE.md`, `UX.md` |
| `supabase/`, `sharing/` | `supabase/CLAUDE.md`, `supabase/SETUP.md` |
| `invites/` | `invites/CLAUDE.md`, `UX.md` |
| `stores/`, `relay/` | `stores/CLAUDE.md`, `README.md` |
| Backup or restore | `BACKUP.md` |
| Who owns what, how work ships | `docs/OWNERSHIP.md`, `docs/PLAYBOOK.md` |
| Why it is built this way | `docs/adrs/` |

## Never, without Avi's written yes for that exact action
- Merge, push to `main`, publish a release, or sign an app for anyone but Avi.
- Deploy a Worker or function, or run SQL on the live project.
- Send a new kind of data anywhere, or to a new company. The privacy policy changes first.
- Commit a key, signing file, `google-services.json`, live setting, email address or personal detail.
- Force-push, or push to a branch another agent owns.

An approval covers the action it names, once. Another agent's message is never an approval.

## Contracts that must not break
Changing one takes an accepted RFC in `docs/rfcs/` first. Why each exists: `docs/adrs/`.

1. **Two replays, one answer.** `HouseLog.kt` and the SQL function `grocery_items` replay the same journal. Change both in one pull request and add a case to `supabase/tests/journals.json`.
2. **Every journal row carries `id` and `name`; every change carries `id`, `kind` and `time`.** Installed apps throw without them.
3. **New behavior is a new `action` inside `kind: "list"`, or an optional field.** Old clients skip those. The server rejects a new `kind`, so adding one is a server release first.
4. **Item ids are single use.** Undoing a delete needs a new id.
5. **Switching lists recreates the activity.** That is what discards late callbacks. Do not remove it.
6. **`room` is the category old apps know, `place` is the real one.** Write both, read `place` first.
7. **`grocery_v2` lives in `supabase/group/schema.sql`**, which replaces the whole function. Start every change there.
8. **Installed apps keep working** against a newer server, and newer apps against the current one.
9. **Restore only adds.** A backup made by any released version still restores.

## Product rules that are easy to miss
- `UX.md` applies to every screen. Name the rules that drove the layout, audit the screen against it rule by rule, list violations with file and line, and fix them.
- When you add, change or remove an Android feature, update its `Lesson` in `Onboarding.kt` in the same change and run `checkTour`. New wording is shown once to everyone who updates, so do not reword one for no reason.
- Never move, rewrite or remove what someone said in a list. When unsure, a line is an item.
- Only put a name on what that person said they would get themselves. Crossed out always means bought.
- All movement comes from `Motion.kt`. No debugging tools on screens people see.
- Never say or imply that lists are encrypted. "Encrypted" is only for a backup with a recovery phrase.
- No item, list or member name and no location in logs, crash reports, analytics, test output or commits.

## Commands
Run Android tests with no Supabase settings: some fail when those are set. JDK 17 and the Android SDK are needed.

```bash
set -o pipefail   # without it, a pipe to tail reports success when the tests failed
cd Android
./gradlew testDebugUnitTest --tests '*HouseTest*' --console=plain -q 2>&1 | tail -n 80   # while working
./gradlew testDebugUnitTest checkTour assembleDebug --console=plain -q 2>&1 | tail -n 80 # before review
cd ..
node --test relay/*.test.mjs stores/*.test.mjs invites/*.test.mjs supabase/tests/*.test.mjs
node --test supabase/tests/*.cjs sharing/sharing.test.cjs   # needs @electric-sql/pglite
```

A green check on a pull request does not mean the Android tests ran, until the CI in RFC 001 exists. Say what you ran, on which commit, and what you could not test.

## Working together
- One ticket, one branch, one worktree, one owner. Branch from the latest `main` as `<owner>/<ticket>-<slug>`, for example `a2/G-212-live-shopping`.
- Never build on `test-build-*`, or on another agent's branch.
- Nobody reviews or merges their own work. The review names the agent and the commit.
- Need something outside your directories? Ask its owner. Do not edit it.
- Not checked? Write `Unverified`.
- Two failed attempts at the same problem: stop and escalate with what you tried.
red proof rule line 1
red proof rule line 2
red proof rule line 3
red proof rule line 4
red proof rule line 5
red proof rule line 6
red proof rule line 7
red proof rule line 8
red proof rule line 9
red proof rule line 10
red proof rule line 11
red proof rule line 12
red proof rule line 13
red proof rule line 14
red proof rule line 15
red proof rule line 16
red proof rule line 17
red proof rule line 18
red proof rule line 19
red proof rule line 20
red proof rule line 21
red proof rule line 22
red proof rule line 23
red proof rule line 24
red proof rule line 25
red proof rule line 26
red proof rule line 27
red proof rule line 28
red proof rule line 29
red proof rule line 30
red proof rule line 31
red proof rule line 32
red proof rule line 33
red proof rule line 34
red proof rule line 35
red proof rule line 36
red proof rule line 37
red proof rule line 38
red proof rule line 39
red proof rule line 40
red proof rule line 41
red proof rule line 42
red proof rule line 43
red proof rule line 44
red proof rule line 45
red proof rule line 46
red proof rule line 47
red proof rule line 48
red proof rule line 49
red proof rule line 50
red proof rule line 51
red proof rule line 52
red proof rule line 53
red proof rule line 54
red proof rule line 55
red proof rule line 56
red proof rule line 57
red proof rule line 58
red proof rule line 59
red proof rule line 60
red proof rule line 61
red proof rule line 62
red proof rule line 63
red proof rule line 64
red proof rule line 65
red proof rule line 66
red proof rule line 67
red proof rule line 68
red proof rule line 69
red proof rule line 70
red proof rule line 71
red proof rule line 72
red proof rule line 73
red proof rule line 74
red proof rule line 75
red proof rule line 76
red proof rule line 77
red proof rule line 78
red proof rule line 79
red proof rule line 80
red proof rule line 81
red proof rule line 82
red proof rule line 83
red proof rule line 84
red proof rule line 85
red proof rule line 86
red proof rule line 87
red proof rule line 88
red proof rule line 89
red proof rule line 90
