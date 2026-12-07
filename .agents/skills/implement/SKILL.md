---
name: implement
description: "Implement a piece of work based on a spec or set of tickets."
disable-model-invocation: true
---

Implement the work described by the user in the spec or tickets.

If the user passes a ticket reference, fetch it from the issue tracker and state its title before starting. If the reference is ambiguous, ask.

Before loading domain docs or planning TDD, check `git log --oneline --grep="#<n>" -n 5` and `gh pr list --search "#<n>" --state all`. If commits on the current branch already satisfy every acceptance criterion, verify them with tests/checks and report the unpushed or unclosed state instead of re-implementing.

Call the Skill tool with "tdd" where possible, at pre-agreed seams.

Run typechecking regularly, single test files regularly, and the full test suite once at the end.

Once done, commit your work to the current branch.

Then call the Skill tool with "code-review" to review the work. Commit any fixes on top.
