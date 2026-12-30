# RFC 000: Title

**Status:** Draft · Accepted · Superseded | **Author:** A | **Architect approval:** A1, date | **Avi approval:** needed for / date
**Tickets:** G-

<!-- Contract first: other agents build from this without asking you. Two pages at most. Delete nothing: write "None" and why. Once Accepted, sections 3 to 5 are frozen. Public repository: keep abuse weaknesses and live settings out. -->

## 1. Problem and goal
Who has the problem, what they do today, and how we know it is solved. One line on what this does not do.

## 2. What people see
Exact words for every button, line, error, empty and offline state. The `UX.md` rules that drove it. Which movement from `Motion.kt`.

## 3. Contract
Exact JSON for each `house_changes` payload. Exact SQL signature, grants, limits and errors. Exact HTTP request and answer.
Say who may call it, what a repeated call does, and what happens when two people do it at once.

## 4. Replay and `journals.json`
Does the open list change? If so: the rule in one sentence, and the cases to add. If not: the case that proves it doesn't.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app | |
| Android app without the new server | |
| Browser page left open since before the deploy | |
| Backup made before, restored after, and the reverse | |

## 6. Onboarding
The `Lesson` that changes and its exact words, or why none does.

## 7. Privacy and vendors
New data, who can read it, how long it stays, which company receives it. The exact policy text to publish first. Play Data safety answers that change.

## 8. Flag, rollout, rollback
Flag name and default. Order of deploys. What to undo first, and what stays behind after the undo.

## 9. Verification
Automated tests by name. Real-phone steps, five at most. What stays untested.

## 10. Alternatives and open questions
What was rejected and why, in one line each. Questions for Avi, each with a recommendation.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
