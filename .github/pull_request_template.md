<!-- Keep it short. Delete sections that don't apply and say why in one line. Public repository: no keys, emails or personal data. -->
**Ticket:** G- · **RFC:** none / 00X · **Owner:** A · **Reviewer:** A

## What changes for people
<!-- One or two sentences. Screenshot at 320 dp with 1.5x text if anything is visible. -->

## Checks
Commit tested: `            `
- [ ] Android tests pass **without** Supabase settings: `testDebugUnitTest`
- [ ] `checkTour` passes, and the `Lesson` in `Onboarding.kt` matches the feature
- [ ] Server tests pass: `node --test …`
- [ ] Replay changed? `HouseLog.kt` and `grocery_items` changed together, with a new case in `journals.json`
- [ ] Old apps: the last public version still reads and writes the same list
- [ ] Browser guests: still works, or not affected
- [ ] `UX.md`: rules that drove the layout, violations found and fixed (file and line)
- [ ] Movement comes from `Motion.kt`

## Risk
- **Flag:** name, and off by default? / none, because
- **Privacy:** new data, recipient or retention? / none. Policy text changed first?
- **Server first?** what has to be live before the app, and how to undo it
- **Limits or cost:**

## Real phone
<!-- What to try, in at most five steps. Or: not visible to people. -->

## Not tested
<!-- Be blunt. "Nothing" is rarely true. -->
