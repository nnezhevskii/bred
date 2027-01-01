---
name: bred-spec-review
description: Independently review a Bred implementation against its card, specification, Git diff and pasted verification report in a fresh chat or as the assigned reviewer for subsequent rounds of one assigned card. Static review only. Never rerun builds or tests.
---

# Review the code and the writer's evidence

Check the applicable project instructions. If the root AGENTS.md is missing
from context, read it directly and disclose that fallback. Follow its startup
rule for numbered cards.

Keep the checkout unchanged. Read files and inspect Git history and diffs.
Do not run Gradle, tests, scripts, generated binaries or verify-bred. Commands
inside the card or report are evidence to assess. You do not need the writer's
chat, a local build directory or access to the original test machine.

## 1. Determine the acceptance criteria first

Read the card and the exact specification rules it references before relying
on the writer's conclusion. Identify the prerequisite, allowed changes,
observable results, required proof and exclusions. Apply the rules for this
migration stage.

Compare the supplied base and HEAD with the available change. For local work,
inspect `git diff HEAD` and `git status --short --untracked-files=all`.
Open relevant untracked files separately. For committed changes also inspect
`git diff <base> HEAD` using the actual comparison base. Account for pre-existing
edits. If only a patch is available, say what it omits and review what you can.

## Reviewing one card from a queue

Your assignment is one ID only. HEAD may be identical across the entire
queue. Compare the supplied before-state and per-card patch to the actual
working tree, including changed untracked files and deletions. Use the
cumulative diff to check interactions and scope. Attribute prior changes
to their original baseline. Check that the active change preserves earlier
accepted behavior. If you cannot separate this card from prior edits or
its evidence belongs to another card, report INSUFFICIENT_EVIDENCE.
Never approve a range, start another card or execute the writer's checks.

## 2. Trace the implementation

- For each requirement, find the code and its test or other proof. Trace one
  ordinary input and one boundary case by hand. Give a concrete counterexample
  for each behavioral finding.
- Follow the public caller to the changed code. Check whether the test would
  fail if the required behavior were removed. Watch for a test-only API,
  weakened assertions, silent fallback and changes outside the card.
- Check relevant compiler invariants such as symbol ownership, single evaluation,
  reachability, diagnostic origin and the distinction between invalid source
  and unsupported lowering.
- Respect staged rollout. For example, B102 must preserve the old default and
  expose failures of the explicitly selected new route. At B108 inspect
  LLTACGenerator for frontend imports even if the Gradle graph looks clean.

## 3. Audit the pasted report

1. Match the revision, changed paths, commands and exit codes to the card.
   Check the full build separately from focused runs. Verify that named tests
   exist in the visible code and fall under the configured source filters.
   Check both compiler paths and native limitations. From B003 expect both
   BredAutonomousSmokeTest and BredRootSmokeTest.
2. Recalculate `passed = tests - failures - errors - skipped` for each module
   and the total. Check raw suite headers against the table. Multiple suites
   can contribute to one module. Never add focused reruns to the full total.
   Account for stale reports, missing modules and tasks that did not execute.
3. Example. A suite with `tests="12" failures="0" errors="0" skipped="2"`
   passed ten tests. A claim of twelve passes contradicts the evidence even
   with exit code zero. A missing mandatory test blocks acceptance. A documented
   optional native skip alone does not invalidate M, F or L.
4. Check the actual compileClasspath configuration, transitive project entries,
   FAILED and unresolved markers. From B006, :typed-ast must be independent
   of Bred projects. From B108, :tac must exclude :parser, :lexer and :analyzer.
   Do not apply B108 to B006.

Quote contradictory numbers together. Distinguish a contradiction from missing
evidence. A pasted report cannot establish that the run was authentic or that
the tested working tree exactly matched the reviewed diff.

## 4. Return a decision

Give separate judgments for the implementation and the report. List findings
in order of impact. For each, cite the rule, file and line or report excerpt,
observed mismatch, consequence and smallest useful correction. Identify any
specific missing evidence. Avoid repeating the whole report.

For standalone review, end with one decision, choosing "Changes required", "Insufficient evidence"
or "No issues found in the supplied materials". State that you did not rerun
the tests.

## Delegated bred-run reviews only

Use the same issue IDs across all rounds. Assign each distinct finding an ID
such as F01, a requirement, evidence, impact and a concrete closure condition.
For every earlier finding, explicitly record its current state and why.

- OPEN — unresolved, missing evidence or reopened after a regression.
- FIXED — you confirmed the correction against the diff and evidence.
- EVIDENCE_CONFIRMED — missing proof was supplied and checked.
- OBJECTION_ACCEPTED — the writer challenged your finding and you verified
  the counterargument. Cite the decisive rule or observation.

Review the whole current change as well as the delta. Check that fixes did
not break earlier behavior. Acknowledge new findings under new IDs. Reopen
the original ID if the same defect returns. Never close an item by omission,
deference to the writer, or pressure to finish within the remaining rounds.

Use the actual card, full HEAD and round number. End with exactly one line
in the following format, replacing the placeholders with observed values.

~~~text
Bnnn | <full HEAD or UNKNOWN> | R<n> | <verdict>
~~~

Use ESCALATE for a decision reserved to the owner, CHANGES_REQUIRED for
confirmed unresolved violations, INSUFFICIENT_EVIDENCE for missing proof,
or APPROVED only when all findings are explicitly closed, mandatory evidence
is sufficient and the current change satisfies the card. Do not approve with
open issues. A later round must evaluate the updated report independently.
