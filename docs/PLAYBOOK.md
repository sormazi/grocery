# How we ship

Small changes, off until ready, on `main` within two days. No more stacks of pull requests.

## Trunk and flags
- `main` can always be released. Every branch starts from the latest `main` and lives two days at most.
- Work too big for that ships in slices behind a flag that is off. RFC 001 defines the flags. Until they exist, use a Gradle property that hides the feature, like `GROCERY_GMAIL_SIGN_IN`.
- Do not stack on an unmerged branch. If you must, two deep at most, and say so at the top of the pull request.
- A flag has an owner and an end date. Remove it within two releases of being fully on.
- Order for anything with a server part: server, then app with the flag off, then the flag.

## One worktree per ticket
```bash
git fetch origin
git worktree add ../grocery-G-212 -b a2/G-212-live-shopping origin/main
git worktree remove ../grocery-G-212   # after the merge
```
Never switch branches inside another agent's worktree. Never share a `build/` folder. On one machine, run at most two Gradle builds at a time.

**Several agents on one Mac**
- Run the full Android tests on GitHub: push, and read the `android` check. On the Mac, run only the test classes you changed or need, with `--tests`, and `assembleDebug` when you need an app.
- Never run `gradlew --stop`, and never kill a Gradle or Java process you didn't start. Both end other agents' builds.
- Before a build, count the running ones: `pgrep -fl GradleWrapperMain`. Two or more: wait.
- Set Java and the SDK for your own commands only: `JAVA_HOME=$(/usr/libexec/java_home -v 17) ANDROID_HOME=~/Library/Android/sdk`. Check with `$JAVA_HOME/bin/java -version`: when it isn't 17, use `/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`.
- A test run with no new output for 10 minutes is stuck. Stop your own run and report the last test that started. Don't start it a third time.
- Before the first commit in a clone, set a GitHub noreply address with `git config user.email`. Never commit with the address Git makes up from the computer's name.

## A ticket's life

| State | Moves on when |
|---|---|
| **RFC** | Only if it touches a contract. A1 marks it `Accepted`, and Avi answers the product questions. From then on the contract is frozen |
| **Ready** | Owner, scope, acceptance criteria and dependencies are filled in. Nobody starts before this |
| **In progress** | The owner opens a draft pull request on the first day |
| **CI** | All checks green on the newest commit |
| **Cross-agent review** | A reviewer from `OWNERSHIP.md`, never the author, posts the review line. The reviewer reads the ticket, the whole diff and the changed tests; reads the full test run on GitHub, and runs the tests that matter for the change; and tries to break the change. A new commit needs a new line |
| **Avi phone check** | For anything a person can see or feel: an installable app and at most five steps to try |
| **Merge** | Avi says so for that pull request. Squash, then delete the branch and worktree |

One ticket in progress per agent. Review comes before new work.

**Changing a frozen contract:** stop, comment on the RFC, tag the other owners. A1 answers with a new revision or a no. Nobody works around it in code.

## The week
- **Monday:** Avi orders the queue. A1 confirms what is Ready. One message.
- **Daily:** each agent posts three lines on their ticket: done, next, blocked.
- **Dogfood Friday:** A3 builds one app from `main`. A4 writes at most eight checks. Avi and one roommate use it for real shopping over the weekend. Bugs found become Monday's first tickets.

No other meetings or status documents.

## Releases
1. A3 cuts the app from a commit on `main` with green CI, raises `versionCode`, and writes notes people can understand.
2. A4 installs it over the last public version with real-looking data, and checks that nothing is lost.
3. Avi signs or approves the signing, and tries it.
4. Play internal track once it exists, until then an APK. Then closed testing, then 10%, 50%, 100%.
5. Stop the rollout for lost data, a sync that loses changes, a crash on opening, or anything private shown to the wrong person. Turn the flag off first, then fix. An app cannot be rolled back, only replaced by a higher version.

Before a server deploy: say which commit is live now, how to undo it, and who is watching. Keep the live commit of every Worker and function in the release notes.

## When to escalate

| What happened | To | How fast |
|---|---|---|
| Lost or leaked data, a key in Git | Avi and A1 | At once. Stop other work |
| Live server broken | A3, then Avi | At once |
| A contract is wrong or unclear | A1 | Before writing more code |
| Two owners disagree | A1 decides, or Avi if people would notice | Same day |
| Product or privacy question | Avi, as one question with a recommendation | Batch into Monday unless blocked |
| Two failed attempts at one problem | A stronger model or A1 | Before a third |

## Cost and context
Tokens are spent on thinking, not on re-reading.

**Sessions**
- One ticket per session. `/clear` between tickets.
- In a long ticket, `/compact` at a natural break and say what to keep: `/compact keep: replay contract, row shape, single-use ids, room/place, failing test names, files changed`.
- Do not edit `AGENTS.md` or any `CLAUDE.md` during a ticket. The running session does not see the edit until `/clear` or `/compact`, so agents end up working from different rules. Rule changes get their own pull request.
- Choose the model and effort at the start. Changing the model mid-session reprocesses the whole conversation.

**Output**
- Run the narrowest test, quietly, and keep the tail. Always with `set -o pipefail`, or a failed test looks like a pass:
  ```bash
  set -o pipefail; ./gradlew testDebugUnitTest --tests '*HouseTest*' --console=plain -q 2>&1 | tail -n 80
  ```
- Never paste a full build log or diff into the main session. Give broad searches to a read-only subagent and take back only the answer.
- Review from `git diff origin/main...HEAD`, then open only the files that need context. Never re-scan the repository.
- Prefer `gh`, `jq`, `node --test` and `gradlew` with filters over MCP tools. Connect only the MCP servers the ticket needs.
- Do not ask a model to check again what a test can prove. Put it in CI: `journals.json`, `checkTour`, `gitleaks`, lint.

**Which model**

| Tier | Use it for |
|---|---|
| Strongest reasoning | RFCs, contracts, subtle bugs, architecture review |
| Mid-tier coding | Building to an accepted RFC, tests, refactors in one area |
| Light | Search, summaries, fixtures, release notes |

**Shared settings**, in `~/.claude/settings.json`:
```json
{
  "promptCacheTtl": "1h",
  "env": {
    "ENABLE_TOOL_SEARCH": "auto:5",
    "CLAUDE_AUTOCOMPACT_PCT_OVERRIDE": "70"
  }
}
```
- `promptCacheTtl` needs Claude Code 2.1.242 or later. Writing a one-hour cache costs more than a five-minute one, so it pays off when you leave a session and come back.
- `auto:5` loads tool definitions up front until they fill 5% of the context, and defers them after that. Leaving the line out defers them from the start, which is cheaper with many servers connected.
- `70` compacts at 70% of the window instead of later.

Checked against the Claude Code documentation on December 29, 2026.
