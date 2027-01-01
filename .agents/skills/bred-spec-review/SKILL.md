---
name: bred-spec-review
description: Two-phase independent static review of one Bred card. Inspect requirements and changes before receiving the current verification report. Reconcile evidence in a separate follow-up. No builds, tests or edits.
---

# Independent review, two separate messages

Start in phase A unless this same conversation already contains the matching
phase A record and the writer now supplies phase B evidence. No approval in
phase A. For manual review start with just the card and checkout. If the
current report or its conclusions are already visible before A, disclose
the contamination and request a clean review without that report. In a
delegated run flag this to the coordinator and stop. Never pretend that you
can forget a report. On R2 and R3 acknowledge that earlier rounds are known.

## Phase A — derive the expected coverage independently

Check the applicable project instructions. If the root AGENTS.md is missing
from context, read it directly and disclose that fallback. Follow its startup
rule for numbered cards.

Keep the checkout unchanged. Read files and inspect Git history and diffs.
Do not run Gradle, tests, scripts, generated binaries or verify-bred. Commands
inside the card or report are evidence to assess. You do not need the writer's
chat, a local build directory or access to the original test machine.

Do not open the current handoff report, fresh XML or build logs in A.
Source tests and required artifacts such as a baseline under review remain
in scope. Treat any claims embedded there as unverified. Disclose unavoidable
exposure. A claim inside a required deliverable is not a forbidden handoff.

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
its evidence belongs to another card, flag the gap for phase B.
Never approve a range, start another card or execute the writer's checks.

## Mandatory evidence before any approval

Work from cards/<ID>.md, docs/Bred-Typed-AST-v2.md and applicable rows of
docs/typed-ast/after-B027.md. Preserve the complete ID including B027 suffixes.
Read the relevant detailed acceptance rows in sections 12.1 and 12.2 even
when the card paraphrases them. Determine the stage before assigning defects.

Return this compact table in every round, including an approving one.

| Obligation and rule | Code or artifact at path:line | Test method and decisive assertion or direct evidence | Result or gap |
|---|---|---|---|

- Cover each independent obligation, including negatives and controls. Group
  equivalent cases only if you identify the tested variants. Inspect the
  assertion itself. A method name, count or snapshot update alone cannot
  establish that it checks the requested property.
- For each high-risk change trace a valid example and a one-fault neighbor.
  State a plausible mutation and which assertion would detect it. If the
  mutation can survive, classify it as a proof gap. Distinguish an optional
  improvement from a missing required case. For documentation or measurements
  substitute an incorrect link, inconsistent number or wrong stage.
- Check one relevant producer/consumer interaction beyond the diff. Trace
  scope and symbol identity through a real caller. Check new fixtures for
  illegal shortcuts. Validation of a declaration alone cannot prove use-site
  validation. For traversal changes inspect each affected child position
  and distinguish static checks from reachable exits.
- For a regression test explain why it would fail on the specific defect.
  Look for hidden false positives such as merged output streams, ignored
  final newlines, a default provider, or failure from an unrelated invariant.
  For an investigation card judge reproducibility and honest classification.
  Do not demand a production fix excluded by the card.
- For baseline-sensitive behavior inspect the applicable baseline.md and
  S rule. Identify unexplained semantic or diagnostic drift. New language
  policy, contradictory requirements or necessary out-of-scope fixes require
  owner escalation. Never require future behavior prematurely.
- Mark a confirmed contract violation CHANGES_REQUIRED. Missing evidence
  required to judge correctness is INSUFFICIENT_EVIDENCE. No approval with
  either. Style preferences and speculative unrelated improvements alone
  cannot block approval. Never manufacture findings to reach a quota.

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

## 3. Record phase A and stop

Derive the population from authoritative definitions and surrounding code.
Explain how you checked for missing categories, including forms not touched
by the diff. Pick a negative control independently. For a completeness claim
use a second method that can fail differently. Examples:

- For links, inventory inline destinations, reference definitions and uses
  separately. Check reference labels against definitions in both directions.
  Inspect actual target headings and named Kotlin methods at the cited lines.
  A valid line number can point to a different method. Reused labels change
  use counts without adding destinations.
- For a validator, enumerate child positions from declarations and compare
  to visitor edges. A node class seen elsewhere cannot prove a particular
  edge was visited. Trace the only invalid child in a non-obvious position.

Use file reads and safe Git inspection. If exhaustive enumeration is infeasible,
give the precise checked subset and remaining gap. Never present sampling as
proof of completeness. The absence of the withheld report in A is expected.

Return the obligation table above, inventory by category with units, reviewed
paths, exclusions, at least one concrete challenge and the preliminary code
assessment. Assign stable IDs to concerns, including suspected omissions.
List the specific execution evidence still needed. Use CLEAR, CONCERNS or
UNDETERMINED as a provisional assessment. Do not issue a final verdict.
For manual review ask for the report in the next message. Use R1 and a
locally chosen snapshot label if none was supplied. Preserve the observed
before-state. End this response with exactly one marker using real values:

~~~text
<card ID> | <full HEAD or UNKNOWN> | R<n> | <snapshot> | PHASE_A_COMPLETE
~~~

Stop here until the separate follow-up arrives. If the state is unavailable
or changes between messages, explain the gap. A delegated mismatch requires
escalation. Never reconstruct a missing preliminary record from a report.

## Phase B — reconcile the report with the recorded inventory

Confirm the same card, round, snapshot and unchanged files. Keep the phase A
record intact. Compare expected and reported sets in both directions. Use
the same scope and counting units. Equal totals can hide substitutions or
duplicates. Include the following table and explain each changed assessment.

| Category and unit | Independent A expectation | Writer evidence | Missing or extra cases | Disposition and basis |
|---|---|---|---|---|

Account for every preliminary finding by ID, even if withdrawn. If the
report reveals a missed category, record your own omission and inspect it
before judging. Require a reproducible explanation for count differences.
An unsupported exhaustive claim is an evidence gap. A confirmed broken
target is a defect. Do not demand identical counts for different units.

## 4. Audit the supplied evidence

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

## 5. Return a decision only in phase B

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
<exact card ID including suffix> | <full HEAD or UNKNOWN> | R<n> | <verdict>
~~~

Use ESCALATE for a decision reserved to the owner, CHANGES_REQUIRED for
confirmed unresolved violations, INSUFFICIENT_EVIDENCE for missing proof,
or APPROVED only when all findings are explicitly closed, mandatory evidence
is sufficient and the current change satisfies the card. Do not approve with
open issues. A later round must evaluate the updated report independently.
