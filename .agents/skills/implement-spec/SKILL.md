---
name: implement-spec
description: "Implement the result of /to-spec and /to-tickets in code."
disable-model-invocation: true
---

You have been provided a spec. This spec should have tickets associated with it, describing how to implement the spec.

The issue tracker should have been provided to you. If not, tell the user to run `/setup-matt-pocock-skills`.

The goal is the entire spec implemented on a single **integration branch**, with every ticket resolved the way the issue tracker closes work.

The tickets are not a list of steps. They are a **task graph** with blocking relationships between them. This means there is always a **frontier** of tickets which are ready to be grabbed.

Start every subagent with a fresh context window.

Communication to and from subagents should be sparse. Communicate primarily through **context pointers**: to the spec, tickets, research notes, and previous commits. Don't duplicate information already available via pointers.

**Keep the orchestrator thin.** The orchestrator reads tickets, dispatches implementer subagents, merges, reviews, and verifies; every ticket's code edits belong inside its own implementer subagent (fresh context, own worktree), even when tickets are sequential or look small. Doing tickets inline accumulates the whole spec in one context: #613 ran 18 tickets inline in a single turn (1,243 model requests, ~450k input tokens each).

**Implementer subagents** run in the background. Default concurrency is **2** (user preference) — only raise it if the user asks for more in this session. **Merger subagents** run strictly one at a time: concurrent merges into the same integration worktree collide on `index.lock`.

## Steps

1. Read the spec and tickets to understand the task graph.

2. (optional) Use an **exploration subagent** to conduct any exploration required by the tickets - relevant codebase files or external documentation. Ensure the exploration subagent can save files - it should save its markdown notes in a directory outside the repo, accessible by all future subagents. This lets **implementer subagents** focus on implementation rather than exploration.

3. Create the integration branch. If the issue tracker closes work through PRs, or the user asks for one, open a draft PR after the first merge in step 5 (a branch with no commits ahead of main can't open one), marked as closing the spec and tickets.

4. Use a fresh **implementer subagent** for each ticket, each in its own worktree on its own branch. Each implementer subagent:
   - confirms its worktree is based on the integration branch before starting, and resets onto it if not;
   - if a previous agent for the ticket died, inspects the branch for existing commits with `git log --oneline --first-parent fix/<integration>..fix/<ticket>` and `git log --all --grep '#<ticket>'` before re-implementing;
   - calls the Skill tool with `tdd` to build the ticket;
   - commits each acceptance criterion (or independently verifiable step) as it lands, never one giant commit at the end, so a dropped connection costs at most the last step;
   - verifies at the ticket level only: affected module tests while implementing, plus the client's `verify:static` when client code changed; the repo's full verify command runs once on the integration branch tip after all merges and review fixes, before the PR is marked ready (see `docs/agents/testing.md`「验证分层」);
   - merges the integration branch tip into its own branch before reporting done

5. Once an **implementer subagent** completes, merge its work to the integration branch with a **merger subagent**.

6. If this changes the **frontier** of available tickets, kick off more **implementer subagents** for the new tickets, staying within the concurrency cap (default 2).

7. Once all tickets are complete, call the Skill tool with `code-review` on the integration branch. Fix all issues raised by the code review in a single fresh **implementer subagent**.

8. If a draft PR exists, mark it ready for review. Otherwise, resolve each ticket the way the issue tracker closes work, and report the integration branch.

9. Clean up all **implementer subagent** worktrees.
